package com.skyrocket.core.policy;

import static com.skyrocket.core.billing.BillingFixtures.AGENT;
import static com.skyrocket.core.billing.BillingFixtures.ANY;
import static com.skyrocket.core.support.TestUsers.user;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.matchesPattern;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.skyrocket.core.billing.BillingFixtures;
import com.skyrocket.core.billing.CashDesk;
import com.skyrocket.core.billing.CommissionFixtures;
import com.skyrocket.core.billing.Invoice;
import com.skyrocket.core.billing.PaymentInput;
import com.skyrocket.core.billing.PaymentService;
import com.skyrocket.core.messaging.internal.MemoryMessageBox;
import com.skyrocket.core.quote.Quote;
import com.skyrocket.core.quote.QuoteService;
import com.skyrocket.core.support.IntegrationTest;
import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.web.servlet.MockMvc;

/** Commissions d'un contrat par l'API (contrat {@code policy.yaml}, §5.8, ADR-0050). */
class PolicyCommissionApiTest extends IntegrationTest {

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

    /** Contrat trimestriel émis par « agent » de l'agent général AG-1 (règle à l'encaissement), 1re échéance payée. */
    Policy issued() {
        fixtures = BillingFixtures.withInstalments(quotes, box, "TRIMESTRIEL");
        CommissionFixtures.seller(fixtures.tenant, "agent", "AG-1", "GENERAL_AGENT", "Agence générale Kaloum",
                "COLLECTION");
        Quote ready = fixtures.ready();
        fixtures.as(() -> desk.current(AGENT).orElseGet(() -> desk.open(AGENT, BigDecimal.ZERO)));
        fixtures.as(() -> payments.request(AGENT, ready.id(),
                new PaymentInput("CASH", null, null, null, "Mamadou Diallo")));
        return fixtures.as(() -> policies.bind(AGENT, ready.id(), ANY));
    }

    static String path(UUID policyId) {
        return "/api/v1/policies/" + policyId + "/commissions";
    }

    @Test
    void l_administrateur_voit_toutes_les_lignes() throws Exception {
        Policy policy = issued();
        List<Invoice> invoices = fixtures.as(() -> policies.invoices(AGENT, policy.id()));

        mvc.perform(get(path(policy.id())).with(user("adm", fixtures.tenant, "TENANT_ADMIN")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items", hasSize(4)))
                .andExpect(jsonPath("$.items[0].id").isNotEmpty())
                .andExpect(jsonPath("$.items[0].policy.id").value(policy.id().toString()))
                .andExpect(jsonPath("$.items[0].policy.number").value(policy.number()))
                .andExpect(jsonPath("$.items[0].invoice.id").value(invoices.getFirst().id().toString()))
                .andExpect(jsonPath("$.items[0].invoice.number").value(invoices.getFirst().number()))
                .andExpect(jsonPath("$.items[0].intermediary.code").value("AG-1"))
                .andExpect(jsonPath("$.items[0].intermediary.name").value("Agence générale Kaloum"))
                .andExpect(jsonPath("$.items[0].channel").value("GENERAL_AGENT"))
                .andExpect(jsonPath("$.items[0].rate").value(matchesPattern("^\\d+\\.\\d{4}$")))
                .andExpect(jsonPath("$.items[0].base.amount")
                        .value(invoices.getFirst().netPremium().stripTrailingZeros().toPlainString()))
                .andExpect(jsonPath("$.items[0].base.currency").value("GNF"))
                .andExpect(jsonPath("$.items[0].amount.amount").value(matchesPattern("^\\d+$")))
                .andExpect(jsonPath("$.items[0].status").value("ACQUIRED"))
                .andExpect(jsonPath("$.items[0].acquisition").value("COLLECTION"))
                .andExpect(jsonPath("$.items[0].acquiredOn").isNotEmpty())
                .andExpect(jsonPath("$.items[0].reverses").doesNotExist())
                .andExpect(jsonPath("$.items[1].status").value("PENDING"))
                .andExpect(jsonPath("$.items[1].acquiredOn").doesNotExist())
                .andExpect(jsonPath("$._links.self.href").value(path(policy.id())));
    }

    @Test
    void l_agent_de_l_intermediaire_voit_ses_lignes() throws Exception {
        Policy policy = issued();

        mvc.perform(get(path(policy.id())).with(user("agent", fixtures.tenant, "UNDERWRITER")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items", hasSize(4)))
                .andExpect(jsonPath("$.items[3].intermediary.code").value("AG-1"));
    }

    @Test
    void un_agent_d_une_autre_organisation_ne_voit_rien() throws Exception {
        Policy policy = issued();
        CommissionFixtures.seller(fixtures.tenant, "autre", "CO-9", "BROKER", "Courtier Atlas", null);

        mvc.perform(get(path(policy.id())).with(user("autre", fixtures.tenant, "UNDERWRITER")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items", hasSize(0)));
        mvc.perform(get(path(policy.id())).with(user("solo", fixtures.tenant, "BROKER")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items", hasSize(0)));
    }

    @Test
    void contrat_inconnu_404() throws Exception {
        issued();

        mvc.perform(get(path(UUID.randomUUID())).with(user("adm", fixtures.tenant, "TENANT_ADMIN")))
                .andExpect(status().isNotFound());
    }
}
