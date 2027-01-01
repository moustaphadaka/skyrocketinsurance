package com.skyrocket.core.billing;

import static com.skyrocket.core.billing.BillingFixtures.AGENT;
import static com.skyrocket.core.billing.BillingFixtures.ANY;
import static org.assertj.core.api.Assertions.assertThat;

import com.skyrocket.core.messaging.internal.MemoryMessageBox;
import com.skyrocket.core.policy.Policy;
import com.skyrocket.core.policy.PolicyService;
import com.skyrocket.core.quote.Quote;
import com.skyrocket.core.quote.QuoteService;
import com.skyrocket.core.support.IntegrationTest;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.event.ApplicationEvents;
import org.springframework.test.context.event.RecordApplicationEvents;
import org.springframework.transaction.support.TransactionTemplate;

/** Transitions des lignes de commission (§5.8, ADR-0050) : une acquisition ne se fait qu'une fois. */
@RecordApplicationEvents
class CommissionsTest extends IntegrationTest {

    @Autowired
    Commissions commissions;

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

    @Autowired
    TransactionTemplate transactions;

    @Autowired
    ApplicationEvents events;

    @Test
    void un_double_paiement_n_acquiert_qu_une_fois() {
        BillingFixtures fixtures = BillingFixtures.withInstalments(quotes, box, "TRIMESTRIEL");
        CommissionFixtures.seller(fixtures.tenant, "agent", "AG-1", "GENERAL_AGENT", "Agent général", "COLLECTION");
        Quote ready = fixtures.ready();
        fixtures.as(() -> desk.current(AGENT).orElseGet(() -> desk.open(AGENT, BigDecimal.ZERO)));
        fixtures.as(() -> payments.request(AGENT, ready.id(),
                new PaymentInput("CASH", null, null, null, "Mamadou Diallo")));
        Policy policy = fixtures.as(() -> policies.bind(AGENT, ready.id(), ANY));
        Invoice second = fixtures.as(() -> policies.invoices(AGENT, policy.id())).get(1);
        Instant at = Instant.now();

        List<CommissionLine> first = fixtures.as(() -> transactions.execute(status -> commissions.paid(second, at)));
        List<CommissionLine> again = fixtures.as(() -> transactions.execute(status -> commissions.paid(second, at)));

        assertThat(first).singleElement().satisfies(line -> {
            assertThat(line.invoiceId()).isEqualTo(second.id());
            assertThat(line.status()).isEqualTo(CommissionStatus.ACQUIRED);
        });
        assertThat(again).isEmpty();
        assertThat(events.stream(CommissionComputed.class)
                .filter(event -> event.lineId().equals(first.getFirst().id())
                        && event.status() == CommissionStatus.ACQUIRED)).hasSize(1);
        assertThat(fixtures.as(() -> commissions.forSubject(policy.id()))).extracting(CommissionLine::status)
                .containsExactly(CommissionStatus.ACQUIRED, CommissionStatus.ACQUIRED, CommissionStatus.PENDING,
                        CommissionStatus.PENDING);
    }
}
