package com.skyrocket.core.policy;

import static com.skyrocket.core.billing.BillingFixtures.AGENT;
import static com.skyrocket.core.billing.BillingFixtures.ANY;
import static com.skyrocket.core.support.TestUsers.user;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.nullValue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import com.skyrocket.core.billing.BillingFixtures;
import com.skyrocket.core.billing.CashDesk;
import com.skyrocket.core.billing.Invoice;
import com.skyrocket.core.billing.PaymentInput;
import com.skyrocket.core.billing.PaymentService;
import com.skyrocket.core.messaging.internal.MemoryMessageBox;
import com.skyrocket.core.quote.Quote;
import com.skyrocket.core.quote.QuoteService;
import com.skyrocket.core.support.IntegrationTest;
import com.skyrocket.core.support.OwnerDatabase;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.ZoneOffset;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.JwtRequestPostProcessor;
import org.springframework.test.web.servlet.MockMvc;

/**
 * Portefeuille « Impayés » par l'API ({@code GET /api/v1/receivables}, contrat {@code policy.yaml}) : échéances émises
 * en retard des contrats en cours, triées par retard, avec l'étape de la procédure et la prochaine ; souscripteurs et
 * administrateurs seulement ; pagination par curseur.
 */
class ReceivablesApiTest extends IntegrationTest {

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
    PolicyReceivables receivables;

    @Autowired
    MemoryMessageBox box;

    BillingFixtures fixtures;

    JwtRequestPostProcessor agent() {
        return user("agent", fixtures.tenant, "UNDERWRITER");
    }

    static LocalDate today() {
        return LocalDate.now(ZoneOffset.UTC);
    }

    /** Contrat trimestriel émis dans dix jours, la première échéance payée, dans le locataire des fixtures. */
    Policy issued() {
        if (fixtures == null) {
            fixtures = BillingFixtures.withInstalments(quotes, box, "TRIMESTRIEL");
        }
        Quote ready = fixtures.ready(today().plusDays(10));
        fixtures.as(() -> desk.current(AGENT).orElseGet(() -> desk.open(AGENT, BigDecimal.ZERO)));
        fixtures.as(() -> payments.request(AGENT, ready.id(),
                new PaymentInput("CASH", null, null, null, "Mamadou Diallo")));
        return fixtures.as(() -> policies.bind(AGENT, ready.id(), ANY));
    }

    /** La deuxième échéance du contrat, ramenée {@code days} jours avant aujourd'hui. */
    Invoice late(Policy policy, int days) {
        Invoice second = fixtures.as(() -> policies.invoices(AGENT, policy.id())).get(1);
        OwnerDatabase.execute("update billing.invoice set due_date = '%s' where id = '%s'"
                .formatted(today().minusDays(days), second.id()));
        return second;
    }

    @Test
    void les_impayes_sont_tries_par_retard() throws Exception {
        Policy slightly = issued();
        Policy badly = issued();
        issued();
        Invoice five = late(slightly, 5);
        Invoice twenty = late(badly, 20);

        mvc.perform(get("/api/v1/receivables").with(agent()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items", hasSize(2)))
                .andExpect(jsonPath("$.items[0].invoice.id").value(twenty.id().toString()))
                .andExpect(jsonPath("$.items[0].invoice.number").value(twenty.number()))
                .andExpect(jsonPath("$.items[0].invoice.instalment").value(2))
                .andExpect(jsonPath("$.items[0].invoice.instalments").value(4))
                .andExpect(jsonPath("$.items[0].policy.id").value(badly.id().toString()))
                .andExpect(jsonPath("$.items[0].policy.number").value(badly.number()))
                .andExpect(jsonPath("$.items[0].policy.status").value("IN_FORCE"))
                .andExpect(jsonPath("$.items[0].party.id").value(badly.partyId().toString()))
                .andExpect(jsonPath("$.items[0].party.displayName").value(badly.partyName()))
                .andExpect(jsonPath("$.items[0].dueDate").value(today().minusDays(20).toString()))
                .andExpect(jsonPath("$.items[0].daysOverdue").value(20))
                .andExpect(jsonPath("$.items[0].total.amount").value(twenty.total().stripTrailingZeros().toPlainString()))
                .andExpect(jsonPath("$.items[0].total.currency").value("GNF"))
                .andExpect(jsonPath("$.items[0].stage").value("OVERDUE"))
                .andExpect(jsonPath("$.items[0].nextStep").value("FORMAL_NOTICE"))
                .andExpect(jsonPath("$.items[0].nextStepOn").value(today().minusDays(10).toString()))
                .andExpect(jsonPath("$.items[0]._links.policy.href").value("/api/v1/policies/" + badly.id()))
                .andExpect(jsonPath("$.items[0]._links.self.href")
                        .value("/api/v1/policies/" + badly.id() + "/invoices/" + twenty.id()))
                .andExpect(jsonPath("$.items[1].invoice.id").value(five.id().toString()))
                .andExpect(jsonPath("$.items[1].daysOverdue").value(5))
                .andExpect(jsonPath("$.items[1].nextStepOn").value(today().plusDays(5).toString()))
                .andExpect(jsonPath("$.nextCursor").value(nullValue()));
    }

    @Test
    void l_etape_et_la_prochaine_etape_sont_donnees() throws Exception {
        Policy policy = issued();
        Invoice second = late(policy, 12);
        fixtures.as(() -> receivables.dun(second.id(), today()));

        mvc.perform(get("/api/v1/receivables").with(agent()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items", hasSize(1)))
                .andExpect(jsonPath("$.items[0].stage").value("FORMAL_NOTICE"))
                .andExpect(jsonPath("$.items[0].nextStep").value("SUSPENSION"))
                .andExpect(jsonPath("$.items[0].nextStepOn").value(today().plusDays(30).toString()));
    }

    @Test
    void le_courtier_n_y_a_pas_acces() throws Exception {
        fixtures = BillingFixtures.withInstalments(quotes, box, "TRIMESTRIEL");

        mvc.perform(get("/api/v1/receivables").with(user("courtier", fixtures.tenant, "BROKER")))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("ACCESS_DENIED"));
    }

    @Test
    void la_pagination_suit_le_curseur() throws Exception {
        Policy first = issued();
        Policy second = issued();
        Invoice older = late(first, 9);
        Invoice newer = late(second, 3);

        String body = mvc.perform(get("/api/v1/receivables").param("limit", "1").with(agent()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items", hasSize(1)))
                .andExpect(jsonPath("$.items[0].invoice.id").value(older.id().toString()))
                .andExpect(jsonPath("$.nextCursor").isString())
                .andExpect(jsonPath("$._links.next.href").isString())
                .andReturn().getResponse().getContentAsString();
        String cursor = JsonPath.read(body, "$.nextCursor");

        mvc.perform(get("/api/v1/receivables").param("limit", "1").param("cursor", cursor).with(agent()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items", hasSize(1)))
                .andExpect(jsonPath("$.items[0].invoice.id").value(newer.id().toString()))
                .andExpect(jsonPath("$.nextCursor").value(nullValue()));
    }
}
