package com.skyrocket.core.attestation;

import static com.skyrocket.core.billing.BillingFixtures.AGENT;
import static com.skyrocket.core.billing.BillingFixtures.ANY;
import static com.skyrocket.core.support.TestUsers.user;
import static org.hamcrest.Matchers.matchesPattern;
import static org.hamcrest.Matchers.startsWith;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.skyrocket.core.billing.BillingFixtures;
import com.skyrocket.core.billing.CashDesk;
import com.skyrocket.core.billing.PaymentInput;
import com.skyrocket.core.billing.PaymentService;
import com.skyrocket.core.messaging.internal.MemoryMessageBox;
import com.skyrocket.core.policy.Policy;
import com.skyrocket.core.policy.PolicyService;
import com.skyrocket.core.product.studio.PublishedProducts;
import com.skyrocket.core.quote.Quote;
import com.skyrocket.core.quote.QuoteService;
import com.skyrocket.core.support.IntegrationTest;
import java.math.BigDecimal;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.JwtRequestPostProcessor;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/** Attestation du contrat et annulation par l'API (contrat {@code attestation.yaml}). */
class AttestationApiTest extends IntegrationTest {

    @Autowired
    MockMvc mvc;

    @Autowired
    QuoteService quotes;

    @Autowired
    PaymentService payments;

    @Autowired
    CashDesk desk;

    @Autowired
    PolicyService policies;

    @Autowired
    MemoryMessageBox box;

    BillingFixtures fixtures;

    JwtRequestPostProcessor agent() {
        return user("agent", fixtures.tenant, "UNDERWRITER");
    }

    JwtRequestPostProcessor broker() {
        return user("courtier", fixtures.tenant, "BROKER");
    }

    JwtRequestPostProcessor admin() {
        return user("adm", fixtures.tenant, "TENANT_ADMIN");
    }

    /** Contrat émis depuis un devis déclarant l'immatriculation RC-4521-AB, payé en espèces. */
    Policy issued() {
        fixtures = BillingFixtures.withQuestionnaire(quotes, box, "RC-4521-AB");
        Quote ready = fixtures.ready();
        fixtures.as(() -> desk.current(AGENT).orElseGet(() -> desk.open(AGENT, BigDecimal.ZERO)));
        fixtures.as(() -> payments.request(AGENT, ready.id(),
                new PaymentInput("CASH", null, null, null, "Mamadou Diallo")));
        return fixtures.as(() -> policies.bind(AGENT, ready.id(), ANY));
    }

    Attestation attestationOf(Policy policy) {
        return fixtures.as(() -> policies.attestation(AGENT, policy.id())).orElseThrow();
    }

    static MockHttpServletRequestBuilder revoke(UUID id, String etag, String body) {
        MockHttpServletRequestBuilder request = post("/api/v1/attestations/" + id + "/revocation")
                .header("Idempotency-Key", UUID.randomUUID().toString())
                .contentType(MediaType.APPLICATION_JSON)
                .content(body);
        return etag == null ? request : request.header("If-Match", etag);
    }

    @Test
    void l_attestation_du_contrat_se_lit_avec_son_adresse_de_verification() throws Exception {
        Policy policy = issued();
        Attestation attestation = attestationOf(policy);
        String path = "/api/v1/policies/" + policy.id() + "/attestation";

        mvc.perform(get(path).with(agent()))
                .andExpect(status().isOk())
                .andExpect(header().string("ETag", "\"0\""))
                .andExpect(jsonPath("$.id").value(attestation.id().toString()))
                .andExpect(jsonPath("$.number").value(matchesPattern("^ATT-\\d{4}-\\d{6}$")))
                .andExpect(jsonPath("$.status").value("NOT_YET_VALID"))
                .andExpect(jsonPath("$.policy.id").value(policy.id().toString()))
                .andExpect(jsonPath("$.policy.number").value(policy.number()))
                .andExpect(jsonPath("$.holder").value("Mamadou DIALLO"))
                .andExpect(jsonPath("$.plate").value("RC-4521-AB"))
                .andExpect(jsonPath("$.product").value("Auto Particulier Guinée"))
                .andExpect(jsonPath("$.startsAt").value(policy.startsAt().toString()))
                .andExpect(jsonPath("$.endsOn").value(policy.endsOn().toString()))
                .andExpect(jsonPath("$.issuedBy").value("agent"))
                .andExpect(jsonPath("$.revokedAt").doesNotExist())
                .andExpect(jsonPath("$.verificationUrl").value(startsWith(
                        "http://localhost:8080/verify/attestations/" + attestation.id() + "?s=")))
                .andExpect(jsonPath("$._links.self.href").value("/api/v1/attestations/" + attestation.id()))
                .andExpect(jsonPath("$._links.policy.href").value("/api/v1/policies/" + policy.id()))
                .andExpect(jsonPath("$._links.revoke").doesNotExist());
        mvc.perform(get("/api/v1/attestations/" + attestation.id()).with(broker()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.number").value(attestation.number()))
                .andExpect(jsonPath("$._links.revoke").doesNotExist());
        mvc.perform(get(path).with(admin()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$._links.revoke.href").value(
                        "/api/v1/attestations/" + attestation.id() + "/revocation"));
        mvc.perform(get("/api/v1/policies/" + UUID.randomUUID() + "/attestation").with(agent()))
                .andExpect(status().isNotFound());
        mvc.perform(get(path).with(user("agent", PublishedProducts.newTenant(), "UNDERWRITER")))
                .andExpect(status().isNotFound());
        mvc.perform(get(path)).andExpect(status().isUnauthorized());
    }

    @Test
    void l_administrateur_revoque_sous_if_match() throws Exception {
        Policy policy = issued();
        Attestation attestation = attestationOf(policy);
        String reason = "{\"reason\": \"Émise sur le mauvais véhicule\"}";

        mvc.perform(revoke(attestation.id(), null, reason).with(admin()))
                .andExpect(status().is(428));
        mvc.perform(revoke(attestation.id(), "\"7\"", reason).with(admin()))
                .andExpect(status().isPreconditionFailed());
        mvc.perform(revoke(attestation.id(), "\"0\"", reason).with(agent()))
                .andExpect(status().isForbidden());
        mvc.perform(revoke(attestation.id(), "\"0\"", "{}").with(admin()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors[0].pointer").value("/reason"));
        mvc.perform(revoke(attestation.id(), "\"0\"", reason).with(admin()))
                .andExpect(status().isOk())
                .andExpect(header().string("ETag", "\"1\""))
                .andExpect(jsonPath("$.status").value("REVOKED"))
                .andExpect(jsonPath("$.revokedBy").value("adm"))
                .andExpect(jsonPath("$.revocationReason").value("Émise sur le mauvais véhicule"))
                .andExpect(jsonPath("$.revokedAt").exists())
                .andExpect(jsonPath("$._links.revoke").doesNotExist());
        mvc.perform(revoke(attestation.id(), "\"1\"", reason).with(admin()))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("INVALID_STATE_TRANSITION"));
        mvc.perform(get("/api/v1/policies/" + policy.id() + "/attestation").with(broker()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("REVOKED"));
    }
}
