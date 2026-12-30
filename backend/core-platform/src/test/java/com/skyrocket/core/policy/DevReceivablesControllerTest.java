package com.skyrocket.core.policy;

import static com.skyrocket.core.billing.BillingFixtures.AGENT;
import static com.skyrocket.core.billing.BillingFixtures.ANY;
import static com.skyrocket.core.support.TestUsers.user;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.skyrocket.core.billing.BillingFixtures;
import com.skyrocket.core.billing.CashDesk;
import com.skyrocket.core.billing.Invoice;
import com.skyrocket.core.billing.PaymentInput;
import com.skyrocket.core.billing.PaymentService;
import com.skyrocket.core.messaging.internal.MemoryMessageBox;
import com.skyrocket.core.quote.Quote;
import com.skyrocket.core.quote.QuoteService;
import com.skyrocket.core.support.IntegrationTest;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.ZoneOffset;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.runner.WebApplicationContextRunner;
import org.springframework.test.web.servlet.MockMvc;

/**
 * Passe des impayés à la demande ({@code POST /dev/receivables/sweep}, {@code skyrocket.receivables.dev-sweep=true}
 * seulement) : l'administrateur du locataire la joue pour un contrat, à une date donnée, pour les démonstrations et les
 * parcours de bout en bout.
 */
class DevReceivablesControllerTest extends IntegrationTest {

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
    DunningRepository dunnings;

    @Autowired
    MemoryMessageBox box;

    private BillingFixtures fixtures;

    private Policy bind() {
        Quote ready = fixtures.ready(LocalDate.now(ZoneOffset.UTC).plusDays(10));
        fixtures.as(() -> desk.current(AGENT).orElseGet(() -> desk.open(AGENT, BigDecimal.ZERO)));
        fixtures.as(() -> payments.request(AGENT, ready.id(),
                new PaymentInput("CASH", null, null, null, "Mamadou Diallo")));
        return fixtures.as(() -> policies.bind(AGENT, ready.id(), ANY));
    }

    private Invoice second(Policy policy) {
        return fixtures.as(() -> policies.invoices(AGENT, policy.id())).get(1);
    }

    @Test
    void la_route_de_dev_joue_la_passe_d_un_contrat_a_une_date() throws Exception {
        fixtures = BillingFixtures.withInstalments(quotes, box, "TRIMESTRIEL");
        Policy target = bind();
        Policy untouched = bind();
        LocalDate notice = second(target).dueDate().plusDays(10);

        mvc.perform(post("/dev/receivables/sweep").param("on", notice.toString())
                        .param("policyId", target.id().toString())
                        .with(user("admin", fixtures.tenant, "TENANT_ADMIN")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.reminded").value(1))
                .andExpect(jsonPath("$.noticed").value(1))
                .andExpect(jsonPath("$.suspended").value(0))
                .andExpect(jsonPath("$.cancelled").value(0))
                .andExpect(jsonPath("$.failed").value(0));

        assertThat(fixtures.as(() -> dunnings.find(second(target).id()))).isPresent();
        assertThat(fixtures.as(() -> dunnings.find(second(untouched).id()))).isEmpty();
    }

    @Test
    void elle_est_refusee_a_l_agent() throws Exception {
        fixtures = BillingFixtures.withInstalments(quotes, box, "TRIMESTRIEL");

        mvc.perform(post("/dev/receivables/sweep").param("on", LocalDate.now(ZoneOffset.UTC).toString())
                        .with(user("agent", fixtures.tenant, "UNDERWRITER")))
                .andExpect(status().isForbidden());
    }

    @Test
    void elle_n_existe_pas_hors_dev() {
        WebApplicationContextRunner runner = new WebApplicationContextRunner()
                .withUserConfiguration(DevReceivablesController.class)
                .withBean(ReceivablesSweep.class, () -> mock(ReceivablesSweep.class));

        runner.run(context -> assertThat(context).doesNotHaveBean(DevReceivablesController.class));
        runner.withPropertyValues("skyrocket.receivables.dev-sweep=false")
                .run(context -> assertThat(context).doesNotHaveBean(DevReceivablesController.class));
        runner.withPropertyValues("skyrocket.receivables.dev-sweep=true")
                .run(context -> assertThat(context).hasSingleBean(DevReceivablesController.class));
    }
}
