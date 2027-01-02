package com.skyrocket.core.policy;

import static com.skyrocket.core.billing.BillingFixtures.AGENT;
import static com.skyrocket.core.support.TestUsers.user;
import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.endsWith;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.matchesPattern;
import static org.hamcrest.Matchers.startsWith;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import com.skyrocket.core.billing.BillingFixtures;
import com.skyrocket.core.billing.CashDesk;
import com.skyrocket.core.billing.PaymentInput;
import com.skyrocket.core.billing.PaymentService;
import com.skyrocket.core.messaging.internal.MemoryMessageBox;
import com.skyrocket.core.quote.Quote;
import com.skyrocket.core.quote.QuoteService;
import com.skyrocket.core.support.IntegrationTest;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.JwtRequestPostProcessor;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/** Émission et lecture des contrats par l'API (contrat {@code policy.yaml}). */
class PolicyApiTest extends IntegrationTest {

    static final String POLICIES = "/api/v1/policies";

    @Autowired
    MockMvc mvc;

    @Autowired
    QuoteService quotes;

    @Autowired
    PaymentService payments;

    @Autowired
    CashDesk desk;

    @Autowired
    MemoryMessageBox box;

    BillingFixtures fixtures;

    JwtRequestPostProcessor agent() {
        return user("agent", fixtures.tenant, "UNDERWRITER");
    }

    JwtRequestPostProcessor broker() {
        return user("courtier", fixtures.tenant, "BROKER");
    }

    static MockHttpServletRequestBuilder bind(UUID quoteId, String etag) {
        MockHttpServletRequestBuilder request = post("/api/v1/quotes/" + quoteId + "/bind")
                .header("Idempotency-Key", UUID.randomUUID().toString());
        return etag == null ? request : request.header("If-Match", etag);
    }

    /** Devis prêt à émettre, payé en espèces par l'agent dans sa caisse. */
    Quote paid() {
        Quote ready = fixtures.ready();
        fixtures.as(() -> desk.current(AGENT).orElseGet(() -> desk.open(AGENT, BigDecimal.ZERO)));
        fixtures.as(() -> payments.request(AGENT, ready.id(),
                new PaymentInput("CASH", null, null, null, "Mamadou Diallo")));
        return ready;
    }

    static String etag(Quote quote) {
        return "\"" + quote.version() + "\"";
    }

    @Test
    void emettre_le_devis_paye_renvoie_201_et_le_contrat() throws Exception {
        fixtures = BillingFixtures.withBank(quotes, box);
        Quote ready = paid();

        mvc.perform(get("/api/v1/quotes/" + ready.id()).with(agent()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$._links.bind.href").value("/api/v1/quotes/" + ready.id() + "/bind"));

        var created = mvc.perform(bind(ready.id(), etag(ready)).with(agent()))
                .andExpect(status().isCreated())
                .andExpect(header().string("ETag", "\"0\""))
                .andExpect(header().string("Location", matchesPattern("^/api/v1/policies/[0-9a-f-]{36}$")))
                .andExpect(jsonPath("$.number").value(matchesPattern("^POL-\\d{4}-\\d{6}$")))
                .andExpect(jsonPath("$.status").value("IN_FORCE"))
                .andExpect(jsonPath("$.quote.id").value(ready.id().toString()))
                .andExpect(jsonPath("$.quote.reference").value(ready.reference()))
                .andExpect(jsonPath("$.party.id").value(fixtures.party.toString()))
                .andExpect(jsonPath("$.party.displayName").value("Mamadou DIALLO"))
                .andExpect(jsonPath("$.product.code").value("AUTO-PART-GN"))
                .andExpect(jsonPath("$.product.name").value("Auto Particulier Guinée"))
                .andExpect(jsonPath("$.plan").value("TIERS"))
                .andExpect(jsonPath("$.total.amount").value(ready.total().toPlainString()))
                .andExpect(jsonPath("$.total.currency").value("GNF"))
                .andExpect(jsonPath("$.termMonths").value(12))
                .andExpect(jsonPath("$.startsAt").exists())
                .andExpect(jsonPath("$.endsOn").exists())
                .andExpect(jsonPath("$.issuedBy").value("agent"))
                .andExpect(jsonPath("$.invoices", hasSize(1)))
                .andExpect(jsonPath("$.invoices[0].number").value(matchesPattern("^QUI-\\d{4}-\\d{6}$")))
                .andExpect(jsonPath("$.invoices[0].status").value("PAID"))
                .andExpect(jsonPath("$.invoices[0].paymentMethod").value("CASH"))
                .andExpect(jsonPath("$.invoices[0].paymentReference").value(startsWith("PAI-")))
                .andExpect(jsonPath("$.invoices[0].total.amount").value(ready.total().toPlainString()))
                .andExpect(jsonPath("$.documents", hasSize(3)))
                .andExpect(jsonPath("$.documents[0].kind").value("POLICY_SCHEDULE"))
                .andExpect(jsonPath("$.documents[0].fileName").value(endsWith("-conditions-particulieres.pdf")))
                .andExpect(jsonPath("$.documents[0].mediaType").value("application/pdf"))
                .andExpect(jsonPath("$.documents[0].sha256").value(matchesPattern("^[0-9a-f]{64}$")))
                .andExpect(jsonPath("$.documents[0]._links.download.href").value(
                        matchesPattern("^/api/v1/policies/[0-9a-f-]{36}/documents/[0-9a-f-]{36}$")))
                .andExpect(jsonPath("$.documents[1].kind").value("INVOICE"))
                .andExpect(jsonPath("$.documents[2].kind").value("ATTESTATION"))
                .andExpect(jsonPath("$.documents[2].fileName").value(matchesPattern("^ATT-\\d{4}-\\d{6}-attestation-assurance\\.pdf$")))
                .andExpect(jsonPath("$._links.quote.href").value("/api/v1/quotes/" + ready.id()))
                .andExpect(jsonPath("$._links.party.href").value("/api/v1/parties/" + fixtures.party))
                .andReturn().getResponse();
        String location = created.getHeader("Location");
        String number = JsonPath.read(created.getContentAsString(), "$.number");

        mvc.perform(get(location).with(agent()))
                .andExpect(status().isOk())
                .andExpect(header().string("ETag", "\"0\""))
                .andExpect(jsonPath("$.number").value(number))
                .andExpect(jsonPath("$._links.self.href").value(location));
        mvc.perform(get("/api/v1/quotes/" + ready.id()).with(agent()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("BOUND"))
                .andExpect(jsonPath("$.policy.number").value(number))
                .andExpect(jsonPath("$.policy.boundBy").value("agent"))
                .andExpect(jsonPath("$._links.policy.href").value(location))
                .andExpect(jsonPath("$._links.bind").doesNotExist());
    }

    @Test
    void sans_if_match_428_et_sans_paiement_409() throws Exception {
        fixtures = BillingFixtures.withBank(quotes, box);
        Quote ready = fixtures.ready();

        mvc.perform(bind(ready.id(), null).with(agent()))
                .andExpect(status().isPreconditionRequired())
                .andExpect(jsonPath("$.code").value("PRECONDITION_REQUIRED"));
        mvc.perform(bind(ready.id(), "\"" + (ready.version() + 7) + "\"").with(agent()))
                .andExpect(status().isPreconditionFailed());
        mvc.perform(bind(ready.id(), etag(ready)).with(agent()))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("PAYMENT_REQUIRED"))
                .andExpect(jsonPath("$.detail").value(org.hamcrest.Matchers.containsString(ready.reference())));
        mvc.perform(bind(UUID.randomUUID(), "\"0\"").with(agent()))
                .andExpect(status().isNotFound());
    }

    @Test
    void le_courtier_lit_le_contrat_mais_ne_l_emet_pas() throws Exception {
        fixtures = BillingFixtures.withBank(quotes, box);
        Quote ready = paid();

        mvc.perform(get("/api/v1/quotes/" + ready.id()).with(broker()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$._links.bind").doesNotExist());
        mvc.perform(bind(ready.id(), etag(ready)).with(broker()))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("ACCESS_DENIED"));
        String location = mvc.perform(bind(ready.id(), etag(ready)).with(agent()))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getHeader("Location");
        mvc.perform(get(location).with(broker()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("IN_FORCE"));
        mvc.perform(get(location).with(user("intrus", UUID.randomUUID(), "UNDERWRITER")))
                .andExpect(status().isNotFound());
    }

    @Test
    void le_gestionnaire_sinistres_lit_le_contrat_sans_le_gerer() throws Exception {
        fixtures = BillingFixtures.withBank(quotes, box);
        Quote ready = paid();
        String location = mvc.perform(bind(ready.id(), etag(ready)).with(agent()))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getHeader("Location");
        JwtRequestPostProcessor claims = user("sinistres", fixtures.tenant, "CLAIMS_HANDLER");

        mvc.perform(get(location).with(claims))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("IN_FORCE"));
        mvc.perform(get(location + "/coverage").with(claims))
                .andExpect(status().isOk());
        mvc.perform(get(location + "/transactions").with(claims))
                .andExpect(status().isOk());
        mvc.perform(get("/api/v1/policies").with(claims))
                .andExpect(status().isOk());
        mvc.perform(post(location + "/suspensions").with(claims)
                        .header("If-Match", "\"0\"")
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"effectiveOn\":\"2027-03-01\",\"reason\":\"VEHICLE_IMMOBILISED\"}"))
                .andExpect(status().isForbidden());
    }

    @Test
    void le_document_se_telecharge_en_pdf() throws Exception {
        fixtures = BillingFixtures.withBank(quotes, box);
        Quote ready = paid();
        String body = mvc.perform(bind(ready.id(), etag(ready)).with(agent()))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        String download = JsonPath.read(body, "$.documents[0]._links.download.href");
        String fileName = JsonPath.read(body, "$.documents[0].fileName");
        Integer size = JsonPath.read(body, "$.documents[0].size");

        byte[] pdf = mvc.perform(get(download).with(broker()))
                .andExpect(status().isOk())
                .andExpect(header().string("Content-Type", "application/pdf"))
                .andExpect(header().string("Content-Disposition", "attachment; filename=\"" + fileName + "\""))
                .andReturn().getResponse().getContentAsByteArray();
        assertThat(pdf).hasSize(size);
        assertThat(new String(Arrays.copyOf(pdf, 4), StandardCharsets.US_ASCII)).isEqualTo("%PDF");

        String policyPath = download.substring(0, download.indexOf("/documents/"));
        mvc.perform(get(policyPath + "/documents/" + UUID.randomUUID()).with(agent()))
                .andExpect(status().isNotFound());
    }

    @Test
    void la_liste_filtre_par_client_et_pagine() throws Exception {
        fixtures = BillingFixtures.withBank(quotes, box);
        Quote first = paid();
        String firstNumber = JsonPath.read(mvc.perform(bind(first.id(), etag(first)).with(agent()))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString(), "$.number");
        Quote second = paid();
        String secondNumber = JsonPath.read(mvc.perform(bind(second.id(), etag(second)).with(agent()))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString(), "$.number");

        String page = mvc.perform(get(POLICIES).param("partyId", fixtures.party.toString()).param("limit", "1")
                        .with(broker()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items", hasSize(1)))
                .andExpect(jsonPath("$.items[0].number").value(secondNumber))
                .andExpect(jsonPath("$.items[0].status").value("IN_FORCE"))
                .andExpect(jsonPath("$.items[0].party.displayName").value("Mamadou DIALLO"))
                .andExpect(jsonPath("$.items[0].total.currency").value("GNF"))
                .andExpect(jsonPath("$.items[0]._links.self.href").value(startsWith(POLICIES + "/")))
                .andExpect(jsonPath("$.nextCursor").isString())
                .andExpect(jsonPath("$._links.next.href").exists())
                .andReturn().getResponse().getContentAsString();
        String next = JsonPath.read(page, "$._links.next.href");
        mvc.perform(get(next).with(broker()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items", hasSize(1)))
                .andExpect(jsonPath("$.items[0].number").value(firstNumber))
                .andExpect(jsonPath("$.nextCursor").doesNotExist());
        mvc.perform(get(POLICIES).param("quoteId", first.id().toString()).with(agent()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items", hasSize(1)))
                .andExpect(jsonPath("$.items[0].number").value(firstNumber));
        mvc.perform(get(POLICIES).param("partyId", UUID.randomUUID().toString()).with(agent()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items", hasSize(0)));
        mvc.perform(get(POLICIES).param("limit", "0").with(agent()))
                .andExpect(status().isBadRequest());
    }
}
