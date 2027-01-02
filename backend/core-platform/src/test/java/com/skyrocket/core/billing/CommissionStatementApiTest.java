package com.skyrocket.core.billing;

import static com.skyrocket.core.billing.BillingFixtures.AGENT;
import static com.skyrocket.core.billing.BillingFixtures.ANY;
import static com.skyrocket.core.support.TestUsers.user;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.hasSize;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.skyrocket.core.messaging.internal.MemoryMessageBox;
import com.skyrocket.core.policy.CancellationReason;
import com.skyrocket.core.policy.Policy;
import com.skyrocket.core.policy.PolicyLifecycle;
import com.skyrocket.core.policy.PolicyService;
import com.skyrocket.core.quote.Quote;
import com.skyrocket.core.quote.QuoteService;
import com.skyrocket.core.support.IntegrationTest;
import java.math.BigDecimal;
import java.time.YearMonth;
import java.time.ZoneOffset;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.JwtRequestPostProcessor;
import org.springframework.test.web.servlet.MockMvc;

/** Bordereau mensuel des commissions d'un intermédiaire par l'API (contrat {@code billing.yaml}, §5.8, ADR-0050). */
class CommissionStatementApiTest extends IntegrationTest {

    static final String PATH = "/api/v1/commission-statements";

    @Autowired
    MockMvc mvc;

    @Autowired
    PolicyService policies;

    @Autowired
    PolicyLifecycle lifecycle;

    @Autowired
    Commissions commissions;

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

    JwtRequestPostProcessor admin() {
        return user("adm", fixtures.tenant, "TENANT_ADMIN");
    }

    static String month() {
        return YearMonth.now(ZoneOffset.UTC).toString();
    }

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

    /** Le même contrat, résilié trente jours après son effet : reprise négative du remboursement dans le mois. */
    Policy cancelled() {
        Policy policy = issued();
        fixtures.as(() -> lifecycle.cancel(AGENT, policy.id(), ANY,
                policy.startsAt().atZone(ZoneOffset.UTC).toLocalDate().plusDays(30), CancellationReason.VEHICLE_SOLD,
                null));
        return policy;
    }

    @Test
    void l_agent_voit_le_bordereau_de_son_organisation() throws Exception {
        Policy policy = cancelled();
        List<CommissionLine> acquired = fixtures.as(() -> commissions.forSubject(policy.id())).stream()
                .filter(line -> line.status() == CommissionStatus.ACQUIRED).toList();
        BigDecimal total = acquired.stream().map(CommissionLine::amount).reduce(BigDecimal.ZERO, BigDecimal::add);

        mvc.perform(get(PATH).with(agent()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.organization.code").value("AG-1"))
                .andExpect(jsonPath("$.organization.name").value("Agence générale Kaloum"))
                .andExpect(jsonPath("$.organization.kind").value("GENERAL_AGENT"))
                .andExpect(jsonPath("$.period").value(month()))
                .andExpect(jsonPath("$.lines", hasSize(2)))
                .andExpect(jsonPath("$.lines[0].policy.number").value(policy.number()))
                .andExpect(jsonPath("$.lines[0].status").value("ACQUIRED"))
                .andExpect(jsonPath("$.lines[1].amount.amount").value(containsString("-")))
                .andExpect(jsonPath("$.totals", hasSize(1)))
                .andExpect(jsonPath("$.totals[0].amount").value(total.stripTrailingZeros().toPlainString()))
                .andExpect(jsonPath("$.totals[0].currency").value("GNF"))
                .andExpect(jsonPath("$._links.self.href")
                        .value(PATH + "?period=" + month() + "&organization=AG-1"));
    }

    @Test
    void l_administrateur_choisit_l_organisation() throws Exception {
        cancelled();

        mvc.perform(get(PATH).param("organization", "AG-1").param("period", month()).with(admin()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.organization.code").value("AG-1"))
                .andExpect(jsonPath("$.lines", hasSize(2)));
        mvc.perform(get(PATH).param("organization", "AG-1").param("period", "2020-01").with(admin()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.period").value("2020-01"))
                .andExpect(jsonPath("$.lines", hasSize(0)))
                .andExpect(jsonPath("$.totals", hasSize(0)));
        mvc.perform(get(PATH).param("organization", "INCONNUE").with(admin()))
                .andExpect(status().isNotFound());
    }

    @Test
    void l_administrateur_sans_organisation_400() throws Exception {
        issued();

        mvc.perform(get(PATH).with(admin()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors[0].pointer").value("/organization"))
                .andExpect(jsonPath("$.errors[0].code").value("REQUIRED"));
    }

    @Test
    void un_agent_ne_voit_pas_une_autre_organisation_403() throws Exception {
        issued();
        CommissionFixtures.seller(fixtures.tenant, "autre", "CO-9", "BROKER", "Courtier Atlas", null);

        mvc.perform(get(PATH).param("organization", "CO-9").with(agent()))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("ACCESS_DENIED"));
    }

    @Test
    void un_utilisateur_sans_organisation_403() throws Exception {
        issued();

        mvc.perform(get(PATH).with(user("solo", fixtures.tenant, "UNDERWRITER")))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("ACCESS_DENIED"));
    }

    @Test
    void periode_mal_formee_400() throws Exception {
        issued();

        mvc.perform(get(PATH).param("period", "2027-13").with(agent()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors[0].pointer").value("/period"))
                .andExpect(jsonPath("$.errors[0].code").value("INVALID_FORMAT"));
    }

    @Test
    void une_ligne_en_attente_n_est_pas_au_bordereau() throws Exception {
        issued();

        mvc.perform(get(PATH).with(agent()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.lines", hasSize(1)))
                .andExpect(jsonPath("$.lines[0].status").value("ACQUIRED"));
    }
}
