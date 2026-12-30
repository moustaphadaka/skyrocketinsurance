package com.skyrocket.core.policy;

import static com.skyrocket.core.billing.BillingFixtures.AGENT;
import static com.skyrocket.core.billing.BillingFixtures.ANY;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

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
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Supplier;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.transaction.support.TransactionTemplate;

/** Procédure de non-paiement (§5.7) : une par échéance, au plus une ouverte par contrat, close une fois. */
class DunningPersistenceTest extends IntegrationTest {

    private static final LocalDate NOTICE = LocalDate.of(2027, 4, 25);

    @Autowired
    PolicyService policies;

    @Autowired
    DunningRepository dunnings;

    @Autowired
    PolicyLedger ledger;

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

    private record Issued(BillingFixtures fixtures, Policy policy) {}

    private Issued issued() {
        BillingFixtures fixtures = BillingFixtures.withQuestionnaire(quotes, box, "RC-1234-A");
        Quote ready = fixtures.ready(LocalDate.now(ZoneOffset.UTC).plusDays(10));
        fixtures.as(() -> desk.current(AGENT).orElseGet(() -> desk.open(AGENT, BigDecimal.ZERO)));
        fixtures.as(() -> payments.request(AGENT, ready.id(),
                new PaymentInput("CASH", null, null, null, "Mamadou Diallo")));
        return new Issued(fixtures, fixtures.as(() -> policies.bind(AGENT, ready.id(), ANY)));
    }

    private <T> T inTransaction(Issued issued, Supplier<T> work) {
        return issued.fixtures().as(() -> transactions.execute(status -> work.get()));
    }

    @Test
    void une_procedure_ouverte_par_contrat() {
        Issued issued = issued();
        UUID first = UUID.randomUUID();
        UUID second = UUID.randomUUID();
        UUID document = UUID.randomUUID();
        inTransaction(issued, () -> {
            dunnings.insertNotice(first, issued.policy().id(), NOTICE, document);
            return null;
        });

        Throwable refused = catchThrowable(() -> inTransaction(issued, () -> {
            dunnings.insertNotice(second, issued.policy().id(), NOTICE.plusDays(1), document);
            return null;
        }));

        assertThat(refused).isInstanceOf(DataIntegrityViolationException.class);
        Dunning open = issued.fixtures().as(() -> dunnings.openFor(issued.policy().id())).orElseThrow();
        assertThat(open).isEqualTo(new Dunning(first, issued.policy().id(), NOTICE, document, null, null, null, null,
                null, null));
        assertThat(issued.fixtures().as(() -> dunnings.find(second))).isEmpty();
    }

    @Test
    void la_procedure_suit_ses_etapes_puis_se_clot() {
        Issued issued = issued();
        UUID invoice = UUID.randomUUID();
        UUID suspension = issued.fixtures().as(() -> ledger.transactions(issued.policy().id())).getFirst().id();
        UUID cancellation = suspension;
        inTransaction(issued, () -> {
            dunnings.insertNotice(invoice, issued.policy().id(), NOTICE, null);
            return null;
        });

        boolean suspended = inTransaction(issued,
                () -> dunnings.markSuspended(invoice, NOTICE.plusDays(30), suspension));
        boolean cancelled = inTransaction(issued,
                () -> dunnings.markCancelled(invoice, NOTICE.plusDays(40), cancellation));

        assertThat(suspended).isTrue();
        assertThat(cancelled).isTrue();
        Dunning closed = issued.fixtures().as(() -> dunnings.find(invoice)).orElseThrow();
        assertThat(closed).isEqualTo(new Dunning(invoice, issued.policy().id(), NOTICE, null, NOTICE.plusDays(30),
                suspension, NOTICE.plusDays(40), cancellation, NOTICE.plusDays(40), Dunning.POLICY_ENDED));
        assertThat(issued.fixtures().as(() -> dunnings.openFor(issued.policy().id()))).isEmpty();
        Map<UUID, Dunning> byInvoice =
                issued.fixtures().as(() -> dunnings.forInvoices(List.of(invoice, UUID.randomUUID())));
        assertThat(byInvoice).containsOnlyKeys(invoice);
    }

    @Test
    void close_ne_rouvre_pas() {
        Issued issued = issued();
        UUID invoice = UUID.randomUUID();
        inTransaction(issued, () -> {
            dunnings.insertNotice(invoice, issued.policy().id(), NOTICE, null);
            return null;
        });

        boolean closed = inTransaction(issued, () -> dunnings.close(invoice, NOTICE.plusDays(3), Dunning.PAID));
        boolean again = inTransaction(issued, () -> dunnings.close(invoice, NOTICE.plusDays(4), Dunning.POLICY_ENDED));
        boolean suspendedAfter = inTransaction(issued,
                () -> dunnings.markSuspended(invoice, NOTICE.plusDays(30),
                        issued.fixtures().as(() -> ledger.transactions(issued.policy().id())).getFirst().id()));

        assertThat(closed).isTrue();
        assertThat(again).isFalse();
        assertThat(suspendedAfter).isFalse();
        Dunning dunning = issued.fixtures().as(() -> dunnings.find(invoice)).orElseThrow();
        assertThat(dunning.closedOn()).isEqualTo(NOTICE.plusDays(3));
        assertThat(dunning.outcome()).isEqualTo(Dunning.PAID);
        assertThat(dunning.open()).isFalse();
        UUID next = UUID.randomUUID();
        inTransaction(issued, () -> {
            dunnings.insertNotice(next, issued.policy().id(), NOTICE.plusDays(90), null);
            return null;
        });
        assertThat(issued.fixtures().as(() -> dunnings.openFor(issued.policy().id())))
                .hasValueSatisfying(open -> assertThat(open.invoiceId()).isEqualTo(next));
    }
}
