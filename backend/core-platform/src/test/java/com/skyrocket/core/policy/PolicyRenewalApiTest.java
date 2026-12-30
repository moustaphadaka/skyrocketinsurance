package com.skyrocket.core.policy;

import static com.skyrocket.core.billing.BillingFixtures.AGENT;
import static com.skyrocket.core.billing.BillingFixtures.ANY;
import static com.skyrocket.core.support.TestUsers.user;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.nullValue;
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
import com.skyrocket.core.support.OwnerDatabase;
import com.jayway.jsonpath.JsonPath;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.JwtRequestPostProcessor;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/**
 * Renouvellements par l'API (contrat {@code policy.yaml}) : simulation, proposition sous If-Match, lecture,
 * non-renouvellement, gabarits et portefeuille « À renouveler ». Préavis de 400 jours en test : un contrat annuel qui
 * prend effet dans dix jours est déjà dans sa fenêtre.
 */
class PolicyRenewalApiTest extends IntegrationTest {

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

    static LocalDate today() {
        return LocalDate.now(ZoneOffset.UTC);
    }

    /** Contrat annuel déclaré par questionnaire, payé en espèces, effet dans dix jours. */
    Policy issued() {
        fixtures = BillingFixtures.withQuestionnaire(quotes, box, "RC-1234-A");
        return another(today().plusDays(10));
    }

    /** Autre contrat du même locataire, payé en espèces, effet à la date donnée. */
    Policy another(LocalDate effect) {
        Quote ready = fixtures.ready(effect);
        fixtures.as(() -> desk.current(AGENT).orElseGet(() -> desk.open(AGENT, BigDecimal.ZERO)));
        fixtures.as(() -> payments.request(AGENT, ready.id(),
                new PaymentInput("CASH", null, null, null, "Mamadou Diallo")));
        return fixtures.as(() -> policies.bind(AGENT, ready.id(), ANY));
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
    void la_simulation_donne_la_periode_et_la_prime() throws Exception {
        Policy policy = issued();
        LocalDate next = policy.endsOn().plusDays(1);

        mvc.perform(action(policy, "renewal-simulations", null, "{}").with(agent()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.term").value(2))
                .andExpect(jsonPath("$.mode").value("TACIT"))
                .andExpect(jsonPath("$.startsOn").value(next.toString()))
                .andExpect(jsonPath("$.endsOn").value(next.plusYears(1).minusDays(1).toString()))
                .andExpect(jsonPath("$.versionBefore").value(policy.versionNumber()))
                .andExpect(jsonPath("$.versionAfter").value(policy.versionNumber()))
                .andExpect(jsonPath("$.premiumBefore.currency").value("GNF"))
                .andExpect(jsonPath("$.premiumAfter.amount").isString())
                .andExpect(jsonPath("$.premium.total.currency").value("GNF"))
                .andExpect(jsonPath("$.changes", hasSize(0)))
                .andExpect(jsonPath("$.warnings", hasSize(0)));

        mvc.perform(action(policy, "renewal-simulations", null, "{\"answers\":{\"usage\":\"PROFESSIONNEL\"}}")
                        .with(agent()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.changes[0].question").value("usage"))
                .andExpect(jsonPath("$.changes[0].label").value("Usage du véhicule"))
                .andExpect(jsonPath("$.changes[0].before").value("PRIVE"))
                .andExpect(jsonPath("$.changes[0].after").value("PROFESSIONNEL"));
        mvc.perform(action(policy, "renewal-simulations", null, "{\"answers\":{\"puissanceFiscale\":9}}")
                        .with(agent()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors[0].pointer").value("/answers/puissanceFiscale"));
        mvc.perform(get(path(policy)).with(agent()))
                .andExpect(header().string("ETag", "\"0\""))
                .andExpect(jsonPath("$.renewal").doesNotExist());
        mvc.perform(action(policy, "renewal-simulations", null, "{}").with(broker()))
                .andExpect(status().isForbidden());
    }

    @Test
    void preparer_sous_if_match_rend_la_proposition() throws Exception {
        Policy policy = issued();

        mvc.perform(action(policy, "renewals", "\"0\"", "{\"note\":\"Renouvellement proposé\"}").with(agent()))
                .andExpect(status().isOk())
                .andExpect(header().string("ETag", "\"1\""))
                .andExpect(jsonPath("$.id").isString())
                .andExpect(jsonPath("$.term").value(2))
                .andExpect(jsonPath("$.state").value("PROPOSED"))
                .andExpect(jsonPath("$.mode").value("TACIT"))
                .andExpect(jsonPath("$.startsOn").value(policy.endsOn().plusDays(1).toString()))
                .andExpect(jsonPath("$.versionNumber").value(policy.versionNumber()))
                .andExpect(jsonPath("$.plan").value("TIERS"))
                .andExpect(jsonPath("$.total.currency").value("GNF"))
                .andExpect(jsonPath("$.premium.netPremium.amount").isString())
                .andExpect(jsonPath("$.note").value("Renouvellement proposé"))
                .andExpect(jsonPath("$.preparedBy").value("agent"))
                .andExpect(jsonPath("$.decidedAt").doesNotExist())
                .andExpect(jsonPath("$._links.self.href").value(path(policy) + "/renewal"))
                .andExpect(jsonPath("$._links.policy.href").value(path(policy)));

        mvc.perform(action(policy, "renewals", "\"0\"", "{}").with(agent()))
                .andExpect(status().isPreconditionFailed());
    }

    @Test
    void sans_if_match_428() throws Exception {
        Policy policy = issued();

        mvc.perform(action(policy, "renewals", null, "{}").with(agent()))
                .andExpect(status().isPreconditionRequired());
        mvc.perform(action(policy, "non-renewal", null, "{\"reason\":\"INSURED_REQUEST\"}").with(agent()))
                .andExpect(status().isPreconditionRequired());
    }

    @Test
    void la_proposition_se_lit() throws Exception {
        Policy policy = issued();
        mvc.perform(action(policy, "renewals", "\"0\"", "{}").with(agent())).andExpect(status().isOk());

        mvc.perform(get(path(policy) + "/renewal").with(broker()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.term").value(2))
                .andExpect(jsonPath("$.state").value("PROPOSED"))
                .andExpect(jsonPath("$.changes", hasSize(0)));
        mvc.perform(get(path(policy)).with(agent()))
                .andExpect(header().string("ETag", "\"1\""))
                .andExpect(jsonPath("$.term").value(1))
                .andExpect(jsonPath("$.termStartsOn").value(policy.termStartsOn().toString()))
                .andExpect(jsonPath("$.renewal.term").value(2))
                .andExpect(jsonPath("$.renewal.state").value("PROPOSED"))
                .andExpect(jsonPath("$.renewal.mode").value("TACIT"))
                .andExpect(jsonPath("$.renewal.startsOn").value(policy.endsOn().plusDays(1).toString()))
                .andExpect(jsonPath("$.renewal.total.currency").value("GNF"));
    }

    @Test
    void sans_proposition_404() throws Exception {
        Policy policy = issued();

        mvc.perform(get(path(policy) + "/renewal").with(agent()))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("RESOURCE_NOT_FOUND"));
    }

    @Test
    void ne_pas_renouveler_rend_le_contrat() throws Exception {
        Policy policy = issued();
        mvc.perform(action(policy, "renewals", "\"0\"", "{}").with(agent())).andExpect(status().isOk());

        mvc.perform(action(policy, "non-renewal", "\"1\"", "{\"reason\":\"UNKNOWN\"}").with(agent()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors[0].pointer").value("/reason"));
        mvc.perform(action(policy, "non-renewal", "\"1\"",
                        "{\"reason\":\"INSURED_REQUEST\",\"note\":\"Vend le véhicule\"}").with(agent()))
                .andExpect(status().isOk())
                .andExpect(header().string("ETag", "\"2\""))
                .andExpect(jsonPath("$.status").value("IN_FORCE"))
                .andExpect(jsonPath("$.renewal.state").value("DECLINED"))
                .andExpect(jsonPath("$._templates.preparePolicyRenewal").doesNotExist())
                .andExpect(jsonPath("$._templates.declinePolicyRenewal").doesNotExist());

        mvc.perform(get(path(policy) + "/transactions").with(agent()))
                .andExpect(jsonPath("$.items", hasSize(2)))
                .andExpect(jsonPath("$.items[1].type").value("NON_RENEWAL"))
                .andExpect(jsonPath("$.items[1].reason").value("INSURED_REQUEST"))
                .andExpect(jsonPath("$.items[1].note").value("Vend le véhicule"))
                .andExpect(jsonPath("$.items[1].effectiveOn").value(policy.endsOn().plusDays(1).toString()));
    }

    @Test
    void le_portefeuille_liste_les_contrats_a_renouveler() throws Exception {
        Policy first = issued();
        Policy richer = another(today().plusDays(10));
        Policy later = another(today().plusDays(12));
        OwnerDatabase.execute("update policy.policy set total = total * 2 where id = '%s'".formatted(richer.id()));
        mvc.perform(action(later, "renewals", "\"0\"", "{}").with(agent())).andExpect(status().isOk());
        long days = ChronoUnit.DAYS.between(today(), first.endsOn());

        String page = mvc.perform(get("/api/v1/renewals?limit=2").with(agent()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items", hasSize(2)))
                .andExpect(jsonPath("$.items[0].id").value(richer.id().toString()))
                .andExpect(jsonPath("$.items[1].id").value(first.id().toString()))
                .andExpect(jsonPath("$.items[1].number").value(first.number()))
                .andExpect(jsonPath("$.items[1].party.displayName").isString())
                .andExpect(jsonPath("$.items[1].product.name").isString())
                .andExpect(jsonPath("$.items[1].term").value(1))
                .andExpect(jsonPath("$.items[1].endsOn").value(first.endsOn().toString()))
                .andExpect(jsonPath("$.items[1].daysLeft").value((int) days))
                .andExpect(jsonPath("$.items[1].total.currency").value("GNF"))
                .andExpect(jsonPath("$.items[1].renewal").doesNotExist())
                .andExpect(jsonPath("$.items[1]._links.self.href").value(path(first)))
                .andExpect(jsonPath("$.nextCursor").isString())
                .andReturn().getResponse().getContentAsString();
        String cursor = JsonPath.read(page, "$.nextCursor");

        mvc.perform(get("/api/v1/renewals?limit=2&cursor=" + cursor).with(agent()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items", hasSize(1)))
                .andExpect(jsonPath("$.items[0].id").value(later.id().toString()))
                .andExpect(jsonPath("$.items[0].renewal.state").value("PROPOSED"))
                .andExpect(jsonPath("$.items[0].renewal.term").value(2))
                .andExpect(jsonPath("$.nextCursor").value(nullValue()));

        mvc.perform(action(first, "non-renewal", "\"0\"", "{\"reason\":\"INSURED_REQUEST\"}").with(agent()))
                .andExpect(status().isOk());
        mvc.perform(get("/api/v1/renewals").with(agent()))
                .andExpect(jsonPath("$.items", hasSize(2)))
                .andExpect(jsonPath("$.items[0].id").value(richer.id().toString()))
                .andExpect(jsonPath("$.items[1].id").value(later.id().toString()));
        mvc.perform(get("/api/v1/renewals").with(broker()))
                .andExpect(status().isForbidden());
    }

    @Test
    void les_gabarits_suivent_la_fenetre_et_le_role() throws Exception {
        Policy policy = issued();
        Policy distant = another(today().plusDays(60));

        mvc.perform(get(path(policy)).with(agent()))
                .andExpect(jsonPath("$._templates.preparePolicyRenewal.method").value("POST"))
                .andExpect(jsonPath("$._templates.preparePolicyRenewal.target").value(path(policy) + "/renewals"))
                .andExpect(jsonPath("$._templates.preparePolicyRenewal.title").value("Préparer le renouvellement"))
                .andExpect(jsonPath("$._templates.declinePolicyRenewal.target").value(path(policy) + "/non-renewal"))
                .andExpect(jsonPath("$._templates.declinePolicyRenewal.title").value("Ne pas renouveler"))
                .andExpect(jsonPath("$._templates.declinePolicyRenewal.properties[0].name").value("reason"));
        mvc.perform(get(path(policy)).header("Accept-Language", "en").with(agent()))
                .andExpect(jsonPath("$._templates.preparePolicyRenewal.title").value("Prepare the renewal"))
                .andExpect(jsonPath("$._templates.declinePolicyRenewal.title").value("Do not renew"));
        mvc.perform(get(path(distant)).with(agent()))
                .andExpect(jsonPath("$._templates.preparePolicyRenewal").doesNotExist())
                .andExpect(jsonPath("$._templates.declinePolicyRenewal.target").value(path(distant) + "/non-renewal"));
        mvc.perform(get(path(policy)).with(broker()))
                .andExpect(jsonPath("$._templates.preparePolicyRenewal").doesNotExist())
                .andExpect(jsonPath("$._templates.declinePolicyRenewal").doesNotExist());
    }

    @Test
    void les_quittances_portent_leur_terme() throws Exception {
        Policy policy = issued();

        mvc.perform(action(policy, "renewals", "\"0\"", "{}").with(agent()))
                .andExpect(status().isOk());
        mvc.perform(get(path(policy)).with(agent()))
                .andExpect(jsonPath("$.invoices", hasSize(2)))
                .andExpect(jsonPath("$.invoices[0].term").value(1))
                .andExpect(jsonPath("$.invoices[0].status").value("PAID"))
                .andExpect(jsonPath("$.invoices[1].term").value(2))
                .andExpect(jsonPath("$.invoices[1].instalment").value(1))
                .andExpect(jsonPath("$.invoices[1].status").value("ISSUED"));
    }
}
