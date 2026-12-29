package com.skyrocket.core.policy;

import static com.skyrocket.core.billing.BillingFixtures.AGENT;
import static com.skyrocket.core.billing.BillingFixtures.ANY;
import static com.skyrocket.core.support.TestUsers.user;
import static org.hamcrest.Matchers.hasSize;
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
import com.skyrocket.core.quote.Quote;
import com.skyrocket.core.quote.QuoteService;
import com.skyrocket.core.support.IntegrationTest;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.JwtRequestPostProcessor;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/** Gestion du contrat par l'API (contrat {@code policy.yaml}) : historique, couverture, résiliation, suspension. */
class PolicyLifecycleApiTest extends IntegrationTest {

    @Autowired
    MockMvc mvc;

    @Autowired
    PolicyService policies;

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

    /** Contrat émis, payé en espèces, prenant effet dans dix jours. */
    Policy issued() {
        fixtures = BillingFixtures.withBank(quotes, box);
        Quote ready = fixtures.ready();
        fixtures.as(() -> desk.current(AGENT).orElseGet(() -> desk.open(AGENT, BigDecimal.ZERO)));
        fixtures.as(() -> payments.request(AGENT, ready.id(),
                new PaymentInput("CASH", null, null, null, "Mamadou Diallo")));
        return fixtures.as(() -> policies.bind(AGENT, ready.id(), ANY));
    }

    static LocalDate start(Policy policy) {
        return policy.startsAt().atZone(ZoneOffset.UTC).toLocalDate();
    }

    static String path(Policy policy) {
        return "/api/v1/policies/" + policy.id();
    }

    static MockHttpServletRequestBuilder action(Policy policy, String action, String etag, String body) {
        MockHttpServletRequestBuilder request = post(path(policy) + "/" + action)
                .header("Idempotency-Key", UUID.randomUUID().toString())
                .contentType(MediaType.APPLICATION_JSON)
                .content(body);
        return etag == null ? request : request.header("If-Match", etag);
    }

    @Test
    void simuler_puis_resilier_par_l_api() throws Exception {
        Policy policy = issued();
        LocalDate effect = start(policy).plusDays(30);
        String path = path(policy);

        mvc.perform(get(path).with(agent()))
                .andExpect(status().isOk())
                .andExpect(header().string("ETag", "\"0\""))
                .andExpect(jsonPath("$._links.transactions.href").value(path + "/transactions"))
                .andExpect(jsonPath("$._links.coverage.href").value(path + "/coverage"))
                .andExpect(jsonPath("$._templates.simulateCancellation.target").value(path + "/cancellation-simulations"))
                .andExpect(jsonPath("$._templates.cancel.method").value("POST"))
                .andExpect(jsonPath("$._templates.cancel.target").value(path + "/cancellations"))
                .andExpect(jsonPath("$._templates.cancel.properties[0].name").value("effectiveOn"))
                .andExpect(jsonPath("$._templates.cancel.properties[0].type").value("date"))
                .andExpect(jsonPath("$._templates.suspend.target").value(path + "/suspensions"))
                .andExpect(jsonPath("$._templates.reinstate").doesNotExist());

        mvc.perform(action(policy, "cancellation-simulations", null,
                        "{\"effectiveOn\":\"" + effect + "\",\"reason\":\"VEHICLE_SOLD\"}").with(agent()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.effectiveOn").value(effect.toString()))
                .andExpect(jsonPath("$.reason").value("VEHICLE_SOLD"))
                .andExpect(jsonPath("$.refund.currency").value("GNF"))
                .andExpect(jsonPath("$.unexpiredDays").isNumber())
                .andExpect(jsonPath("$.termDays").isNumber())
                .andExpect(jsonPath("$.attestationRevokedFrom").value(
                        effect.atStartOfDay(ZoneOffset.UTC).toInstant().toString()))
                .andExpect(jsonPath("$.statusAfter").value("CANCELLED"))
                .andExpect(jsonPath("$.cancelledInvoices").value(0))
                .andExpect(jsonPath("$.refundDue.total.currency").value("GNF"))
                .andExpect(jsonPath("$.refundDue.netPremium.amount").isString());

        mvc.perform(action(policy, "cancellations", "\"0\"",
                        "{\"effectiveOn\":\"" + effect + "\",\"reason\":\"VEHICLE_SOLD\",\"note\":\"Vendu\"}")
                        .with(agent()))
                .andExpect(status().isOk())
                .andExpect(header().string("ETag", "\"1\""))
                .andExpect(jsonPath("$.status").value("IN_FORCE"))
                .andExpect(jsonPath("$._templates.cancel").doesNotExist())
                .andExpect(jsonPath("$._templates.suspend").doesNotExist())
                .andExpect(jsonPath("$.documents[3].kind").value("ENDORSEMENT"));

        mvc.perform(get(path + "/transactions").with(broker()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items", hasSize(2)))
                .andExpect(jsonPath("$.items[0].sequence").value(1))
                .andExpect(jsonPath("$.items[0].type").value("NEW_BUSINESS"))
                .andExpect(jsonPath("$.items[0].reason").doesNotExist())
                .andExpect(jsonPath("$.items[1].type").value("CANCELLATION"))
                .andExpect(jsonPath("$.items[1].effectiveOn").value(effect.toString()))
                .andExpect(jsonPath("$.items[1].reason").value("VEHICLE_SOLD"))
                .andExpect(jsonPath("$.items[1].note").value("Vendu"))
                .andExpect(jsonPath("$.items[1].refund.currency").value("GNF"))
                .andExpect(jsonPath("$.items[1].recordedBy").value("agent"))
                .andExpect(jsonPath("$.items[1].endsOn").value(policy.endsOn().toString()));
    }

    @Test
    void l_historique_porte_le_lien_de_l_avenant() throws Exception {
        Policy policy = issued();
        LocalDate effect = start(policy).plusDays(30);
        mvc.perform(action(policy, "cancellations", "\"0\"",
                        "{\"effectiveOn\":\"" + effect + "\",\"reason\":\"VEHICLE_SOLD\"}").with(agent()))
                .andExpect(status().isOk());

        mvc.perform(get(path(policy) + "/transactions").with(agent()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0]._links.endorsement").doesNotExist())
                .andExpect(jsonPath("$.items[1]._links.endorsement.href").value(
                        org.hamcrest.Matchers.startsWith(path(policy) + "/documents/")))
                .andExpect(jsonPath("$._links.self.href").value(path(policy) + "/transactions"));
    }

    @Test
    void suspendre_puis_remettre_en_vigueur_par_l_api() throws Exception {
        Policy policy = issued();
        LocalDate suspension = start(policy).plusDays(10);
        LocalDate reinstatement = suspension.plusDays(20);
        Instant beforeSuspension = Instant.now();

        mvc.perform(action(policy, "suspensions", "\"0\"",
                        "{\"effectiveOn\":\"" + suspension + "\",\"reason\":\"VEHICLE_IMMOBILISED\"}").with(agent()))
                .andExpect(status().isOk())
                .andExpect(header().string("ETag", "\"1\""))
                .andExpect(jsonPath("$._templates.suspend").doesNotExist())
                .andExpect(jsonPath("$._templates.cancel").exists())
                .andExpect(jsonPath("$._templates.reinstate.target").value(path(policy) + "/reinstatements"));
        mvc.perform(action(policy, "reinstatements", "\"1\"",
                        "{\"effectiveOn\":\"" + reinstatement + "\",\"extendTerm\":true}").with(agent()))
                .andExpect(status().isOk())
                .andExpect(header().string("ETag", "\"2\""))
                .andExpect(jsonPath("$.endsOn").value(policy.endsOn().plusDays(20).toString()))
                .andExpect(jsonPath("$._templates.reinstate").doesNotExist())
                .andExpect(jsonPath("$._templates.suspend").exists());

        mvc.perform(get(path(policy) + "/coverage").param("on", suspension.plusDays(1).toString()).with(agent()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.on").value(suspension.plusDays(1).toString()))
                .andExpect(jsonPath("$.status").value("SUSPENDED"))
                .andExpect(jsonPath("$.endsOn").value(policy.endsOn().plusDays(20).toString()))
                .andExpect(jsonPath("$.periods", hasSize(3)))
                .andExpect(jsonPath("$.periods[1].status").value("SUSPENDED"))
                .andExpect(jsonPath("$.periods[1].from").value(suspension.toString()))
                .andExpect(jsonPath("$.periods[1].through").value(reinstatement.minusDays(1).toString()))
                .andExpect(jsonPath("$.periods[2].through").value(policy.endsOn().plusDays(20).toString()));
        mvc.perform(get(path(policy) + "/coverage").param("on", suspension.plusDays(1).toString())
                        .param("asOf", beforeSuspension.toString()).with(broker()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("IN_FORCE"))
                .andExpect(jsonPath("$.endsOn").value(policy.endsOn().toString()))
                .andExpect(jsonPath("$.periods", hasSize(1)));
    }

    @Test
    void if_match_perime_412_et_absent_428() throws Exception {
        Policy policy = issued();
        String body = "{\"effectiveOn\":\"" + start(policy).plusDays(30) + "\",\"reason\":\"VEHICLE_SOLD\"}";

        mvc.perform(action(policy, "cancellations", "\"7\"", body).with(agent()))
                .andExpect(status().isPreconditionFailed())
                .andExpect(jsonPath("$.code").value("PRECONDITION_FAILED"));
        mvc.perform(action(policy, "cancellations", null, body).with(agent()))
                .andExpect(status().isPreconditionRequired());
    }

    @Test
    void date_passee_ou_motif_inconnu_400() throws Exception {
        Policy policy = issued();

        mvc.perform(action(policy, "cancellations", "\"0\"",
                        "{\"effectiveOn\":\"2020-01-01\",\"reason\":\"VEHICLE_SOLD\"}").with(agent()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.errors[0].pointer").value("/effectiveOn"))
                .andExpect(jsonPath("$.errors[0].code").value("OUT_OF_RANGE"));
        mvc.perform(action(policy, "cancellation-simulations", null,
                        "{\"effectiveOn\":\"" + start(policy).plusDays(3) + "\",\"reason\":\"LASSITUDE\"}")
                        .with(agent()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors[0].pointer").value("/reason"))
                .andExpect(jsonPath("$.errors[0].code").value("UNKNOWN_VALUE"));
    }

    @Test
    void simuler_puis_annuler_par_l_api() throws Exception {
        Policy policy = issued();
        String path = path(policy);
        String total = policy.total().stripTrailingZeros().toPlainString();

        mvc.perform(get(path).with(agent()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$._templates.simulateAnnulment.target").value(path + "/annulment-simulations"))
                .andExpect(jsonPath("$._templates.simulateAnnulment.properties[0].name").value("reason"))
                .andExpect(jsonPath("$._templates.annul.target").value(path + "/annulments"))
                .andExpect(jsonPath("$._templates.annul.properties[1].name").value("note"))
                .andExpect(jsonPath("$._templates.issueDuplicate.target").value(path + "/duplicates"))
                .andExpect(jsonPath("$._templates.issueDuplicate.properties[0].name").value("document"));

        mvc.perform(action(policy, "annulment-simulations", null, "{\"reason\":\"ISSUANCE_ERROR\"}").with(agent()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.reason").value("ISSUANCE_ERROR"))
                .andExpect(jsonPath("$.refund.amount").value(total))
                .andExpect(jsonPath("$.refund.currency").value("GNF"))
                .andExpect(jsonPath("$.attestationRevokedAt").exists())
                .andExpect(jsonPath("$.statusAfter").value("VOID"))
                .andExpect(jsonPath("$.cancelledInvoices").value(0))
                .andExpect(jsonPath("$.refundDue.total.amount").value(policy.total().stripTrailingZeros().toPlainString()));
        String body = "{\"reason\":\"ISSUANCE_ERROR\",\"note\":\"Mauvais véhicule\"}";
        mvc.perform(action(policy, "annulments", "\"7\"", body).with(agent()))
                .andExpect(status().isPreconditionFailed());

        mvc.perform(action(policy, "annulments", "\"0\"", body).with(agent()))
                .andExpect(status().isOk())
                .andExpect(header().string("ETag", "\"1\""))
                .andExpect(jsonPath("$.status").value("VOID"))
                .andExpect(jsonPath("$._templates").doesNotExist())
                .andExpect(jsonPath("$.documents[3].kind").value("ENDORSEMENT"));

        mvc.perform(get(path + "/transactions").with(broker()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[1].type").value("ANNULMENT"))
                .andExpect(jsonPath("$.items[1].effectiveOn").value(start(policy).toString()))
                .andExpect(jsonPath("$.items[1].reason").value("ISSUANCE_ERROR"))
                .andExpect(jsonPath("$.items[1].refund.amount").value(total))
                .andExpect(jsonPath("$.items[1].duplicateOf").doesNotExist())
                .andExpect(jsonPath("$.items[1]._links.endorsement").exists());
        mvc.perform(get(path + "/coverage").with(broker()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("VOID"))
                .andExpect(jsonPath("$.periods[0].status").value("VOID"))
                .andExpect(jsonPath("$.periods[0].through").doesNotExist());
        mvc.perform(action(policy, "duplicates", null, "{\"document\":\"POLICY_SCHEDULE\",\"reason\":\"LOST\"}")
                        .with(agent()))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("INVALID_STATE_TRANSITION"));
    }

    @Test
    void delivrer_un_duplicata_par_l_api() throws Exception {
        Policy policy = issued();
        String path = path(policy);

        String location = mvc.perform(action(policy, "duplicates", null,
                        "{\"document\":\"ATTESTATION\",\"reason\":\"LOST\",\"note\":\"Perdue\"}").with(agent()))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.type").value("DUPLICATE"))
                .andExpect(jsonPath("$.sequence").value(2))
                .andExpect(jsonPath("$.duplicateOf").value("ATTESTATION"))
                .andExpect(jsonPath("$.reason").value("LOST"))
                .andExpect(jsonPath("$.note").value("Perdue"))
                .andExpect(jsonPath("$.refund").doesNotExist())
                .andExpect(jsonPath("$._links.document.href").exists())
                .andReturn().getResponse().getHeader("Location");

        mvc.perform(get(location).with(broker()))
                .andExpect(status().isOk())
                .andExpect(header().string("Content-Type", "application/pdf"));
        mvc.perform(get(path).with(agent()))
                .andExpect(status().isOk())
                .andExpect(header().string("ETag", "\"1\""))
                .andExpect(jsonPath("$.status").value("IN_FORCE"))
                .andExpect(jsonPath("$.documents[3].kind").value("ATTESTATION_DUPLICATE"))
                .andExpect(jsonPath("$.documents[3]._links.download.href").value(location));
        mvc.perform(action(policy, "duplicates", null, "{\"document\":\"PERMIS\",\"reason\":\"LOST\"}")
                        .with(agent()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors[0].pointer").value("/document"))
                .andExpect(jsonPath("$.errors[0].code").value("UNKNOWN_VALUE"));
    }

    @Test
    void le_courtier_n_annule_ni_ne_duplique() throws Exception {
        Policy policy = issued();

        mvc.perform(action(policy, "annulments", "\"0\"", "{\"reason\":\"ISSUANCE_ERROR\"}").with(broker()))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("ACCESS_DENIED"));
        mvc.perform(action(policy, "duplicates", null, "{\"document\":\"ATTESTATION\",\"reason\":\"LOST\"}")
                        .with(broker()))
                .andExpect(status().isForbidden());
        mvc.perform(action(policy, "annulments", "\"0\"", "{\"reason\":\"NULLITY\"}").with(agent()))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("DELEGATION_EXCEEDED"));
    }

    @Test
    void le_courtier_lit_sans_gerer() throws Exception {
        Policy policy = issued();

        mvc.perform(get(path(policy)).with(broker()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$._templates").doesNotExist())
                .andExpect(jsonPath("$._links.transactions").exists());
        mvc.perform(action(policy, "cancellations", "\"0\"",
                        "{\"effectiveOn\":\"" + start(policy).plusDays(30) + "\",\"reason\":\"VEHICLE_SOLD\"}")
                        .with(broker()))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("ACCESS_DENIED"));
        mvc.perform(get(path(policy) + "/coverage").with(broker()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("IN_FORCE"))
                .andExpect(jsonPath("$.periods[0].through").value(policy.endsOn().toString()))
                .andExpect(jsonPath("$.asOf").exists());
    }
}
