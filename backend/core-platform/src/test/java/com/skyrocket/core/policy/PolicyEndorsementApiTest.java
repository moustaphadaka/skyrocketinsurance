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
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.JwtRequestPostProcessor;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/** Avenant tarifé par l'API (contrat {@code policy.yaml}) : simulation, confirmation sous If-Match, historique. */
class PolicyEndorsementApiTest extends IntegrationTest {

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

    /** Contrat émis par questionnaire (immatriculation RC-1234-A), payé en espèces, effet dans dix jours. */
    Policy issued() {
        fixtures = BillingFixtures.withQuestionnaire(quotes, box, "RC-1234-A");
        Quote ready = fixtures.ready(LocalDate.now(ZoneOffset.UTC).plusDays(10));
        fixtures.as(() -> desk.current(AGENT).orElseGet(() -> desk.open(AGENT, BigDecimal.ZERO)));
        fixtures.as(() -> payments.request(AGENT, ready.id(),
                new PaymentInput("CASH", null, null, null, "Mamadou Diallo")));
        return fixtures.as(() -> policies.bind(AGENT, ready.id(), ANY));
    }

    static String path(Policy policy) {
        return "/api/v1/policies/" + policy.id();
    }

    static String body(Policy policy, int days) {
        LocalDate effect = policy.startsAt().atZone(ZoneOffset.UTC).toLocalDate().plusDays(days);
        return "{\"effectiveOn\":\"" + effect + "\",\"reason\":\"RISK_CHANGE\","
                + "\"answers\":{\"puissanceFiscale\":9},\"note\":\"Nouveau moteur\"}";
    }

    static MockHttpServletRequestBuilder action(Policy policy, String action, String etag, String body) {
        MockHttpServletRequestBuilder request = post(path(policy) + "/" + action)
                .header("Idempotency-Key", UUID.randomUUID().toString())
                .contentType(MediaType.APPLICATION_JSON)
                .content(body);
        return etag == null ? request : request.header("If-Match", etag);
    }

    @Test
    void la_simulation_donne_la_difference_et_les_changements() throws Exception {
        Policy policy = issued();

        mvc.perform(action(policy, "endorsement-simulations", null, body(policy, 91)).with(agent()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.reason").value("RISK_CHANGE"))
                .andExpect(jsonPath("$.changes", hasSize(1)))
                .andExpect(jsonPath("$.changes[0].question").value("puissanceFiscale"))
                .andExpect(jsonPath("$.changes[0].label").value("Puissance fiscale"))
                .andExpect(jsonPath("$.changes[0].before").value(7))
                .andExpect(jsonPath("$.changes[0].after").value(9))
                .andExpect(jsonPath("$.planBefore").value("TIERS"))
                .andExpect(jsonPath("$.planAfter").value("TIERS"))
                .andExpect(jsonPath("$.annualPremiumBefore.currency").value("GNF"))
                .andExpect(jsonPath("$.annualPremiumAfter.amount").isString())
                .andExpect(jsonPath("$.premiumChange.total.amount").isString())
                .andExpect(jsonPath("$.premiumChange.netPremium.currency").value("GNF"))
                .andExpect(jsonPath("$.warnings", hasSize(0)))
                .andExpect(jsonPath("$.newAttestation").value(false));

        mvc.perform(get(path(policy)).with(agent()))
                .andExpect(header().string("ETag", "\"0\""))
                .andExpect(jsonPath("$.answers.puissanceFiscale").value(7));
    }

    @Test
    void l_avenant_se_confirme_sous_if_match() throws Exception {
        Policy policy = issued();

        mvc.perform(action(policy, "endorsements", "\"0\"", body(policy, 91)).with(agent()))
                .andExpect(status().isOk())
                .andExpect(header().string("ETag", "\"1\""))
                .andExpect(jsonPath("$.answers.puissanceFiscale").value(9))
                .andExpect(jsonPath("$.inputs.puissanceFiscale").value(9))
                .andExpect(jsonPath("$._templates.endorsePolicy.target").value(path(policy) + "/endorsements"));

        mvc.perform(action(policy, "endorsements", "\"0\"", body(policy, 92)).with(agent()))
                .andExpect(status().isPreconditionFailed());
    }

    @Test
    void sans_if_match_428() throws Exception {
        Policy policy = issued();

        mvc.perform(action(policy, "endorsements", null, body(policy, 30)).with(agent()))
                .andExpect(status().isPreconditionRequired());
    }

    @Test
    void le_gabarit_est_absent_pour_le_courtier() throws Exception {
        Policy policy = issued();

        mvc.perform(get(path(policy)).with(agent()))
                .andExpect(jsonPath("$._templates.endorsePolicy.method").value("POST"))
                .andExpect(jsonPath("$._templates.endorsePolicy.target").value(path(policy) + "/endorsements"))
                .andExpect(jsonPath("$._templates.endorsePolicy.title").value("Modifier le contrat"))
                .andExpect(jsonPath("$._templates.endorsePolicy.properties[0].name").value("effectiveOn"));
        mvc.perform(get(path(policy)).with(broker()))
                .andExpect(jsonPath("$._templates.endorsePolicy").doesNotExist());
        mvc.perform(action(policy, "endorsement-simulations", null, body(policy, 30)).with(broker()))
                .andExpect(status().isForbidden());
    }

    @Test
    void les_transactions_portent_l_avenant() throws Exception {
        Policy policy = issued();
        mvc.perform(action(policy, "endorsements", "\"0\"", body(policy, 91)).with(agent()))
                .andExpect(status().isOk());

        mvc.perform(get(path(policy) + "/transactions").with(broker()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items", hasSize(2)))
                .andExpect(jsonPath("$.items[0].endorsement").doesNotExist())
                .andExpect(jsonPath("$.items[1].type").value("ENDORSEMENT"))
                .andExpect(jsonPath("$.items[1].reason").value("RISK_CHANGE"))
                .andExpect(jsonPath("$.items[1].endorsement.reason").value("RISK_CHANGE"))
                .andExpect(jsonPath("$.items[1].endorsement.changes[0].question").value("puissanceFiscale"))
                .andExpect(jsonPath("$.items[1].endorsement.changes[0].label").value("Puissance fiscale"))
                .andExpect(jsonPath("$.items[1].endorsement.changes[0].after").value(9))
                .andExpect(jsonPath("$.items[1].endorsement.planBefore").value("TIERS"))
                .andExpect(jsonPath("$.items[1].endorsement.annualPremiumAfter.currency").value("GNF"))
                .andExpect(jsonPath("$.items[1].endorsement.premiumChange.total.amount").isString())
                .andExpect(jsonPath("$.items[1].endorsement.invoice.href").isString())
                .andExpect(jsonPath("$.items[1]._links.endorsement.href").isString());
    }

    @Test
    void la_quittance_porte_le_numero_de_l_avenant() throws Exception {
        Policy policy = issued();
        mvc.perform(action(policy, "endorsements", "\"0\"", body(policy, 91)).with(agent()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.invoices", hasSize(2)))
                .andExpect(jsonPath("$.invoices[1].kind").value("PREMIUM"))
                .andExpect(jsonPath("$.invoices[1].endorsement").value(2))
                .andExpect(jsonPath("$.invoices[1].instalment").doesNotExist())
                .andExpect(jsonPath("$.invoices[0].endorsement").doesNotExist());
    }
}
