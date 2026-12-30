package com.skyrocket.core.billing;

import static com.skyrocket.core.billing.BillingFixtures.AGENT;
import static org.assertj.core.api.Assertions.assertThat;

import com.skyrocket.core.billing.InvoiceSettlement.Settlement;
import com.skyrocket.core.billing.InvoiceSettlement.Lines;
import com.skyrocket.core.messaging.internal.MemoryMessageBox;
import com.skyrocket.core.quote.Quote;
import com.skyrocket.core.quote.QuoteService;
import com.skyrocket.core.support.IntegrationTest;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Supplier;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.support.TransactionTemplate;

/** Relances des échéances (§5.7) : une par échéance et par décalage ; échéances émises à relancer du locataire. */
class InvoiceReminderPersistenceTest extends IntegrationTest {

    @Autowired
    Invoices invoices;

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

    private record Scheduled(BillingFixtures fixtures, UUID policy, List<Invoice> invoices) {}

    /** Échéancier trimestriel d'un contrat fictif, première échéance payée en espèces. */
    private Scheduled scheduled() {
        BillingFixtures fixtures = BillingFixtures.withInstalments(quotes, box, "TRIMESTRIEL");
        Quote ready = fixtures.ready();
        fixtures.as(() -> desk.current(AGENT).orElseGet(() -> desk.open(AGENT, BigDecimal.ZERO)));
        PaymentRequest first = fixtures.as(() -> payments.request(AGENT, ready.id(),
                new PaymentInput("CASH", null, null, null, "Mamadou Diallo")));
        UUID policy = UUID.randomUUID();
        List<Invoice> issued = inTransaction(fixtures, () -> invoices.issueSchedule("POLICY", policy,
                "POL-TEST-000001", fixtures.party, ready.price(), ready.effectiveDate(), first, Instant.now(), "agent"));
        return new Scheduled(fixtures, policy, issued);
    }

    private <T> T inTransaction(BillingFixtures fixtures, Supplier<T> work) {
        return fixtures.as(() -> transactions.execute(status -> work.get()));
    }

    @Test
    void une_relance_ne_s_enregistre_qu_une_fois() {
        Scheduled scheduled = scheduled();
        Invoice second = scheduled.invoices().get(1);
        Invoice third = scheduled.invoices().get(2);
        LocalDate on = second.dueDate().minusDays(30);

        boolean recorded = inTransaction(scheduled.fixtures(), () -> invoices.recordReminder(second.id(), -30, on));
        boolean again = inTransaction(scheduled.fixtures(),
                () -> invoices.recordReminder(second.id(), -30, on.plusDays(1)));
        inTransaction(scheduled.fixtures(), () -> invoices.recordReminder(second.id(), -7, on.plusDays(23)));

        assertThat(recorded).isTrue();
        assertThat(again).isFalse();
        assertThat(scheduled.fixtures().as(() -> invoices.reminders(second.id()))).containsExactly(
                new InvoiceReminder(second.id(), -30, on), new InvoiceReminder(second.id(), -7, on.plusDays(23)));
        Map<UUID, List<InvoiceReminder>> both =
                scheduled.fixtures().as(() -> invoices.remindersOf(List.of(second.id(), third.id())));
        assertThat(both).containsOnlyKeys(second.id());
        assertThat(both.get(second.id())).hasSize(2);
        assertThat(scheduled.fixtures().as(() -> invoices.reminders(third.id()))).isEmpty();
    }

    @Test
    void les_quittances_a_relancer_sont_les_echeances_emises_du_locataire() {
        Scheduled scheduled = scheduled();
        Scheduled other = scheduled();
        List<Invoice> issued = scheduled.invoices();
        Settlement settlement = new Settlement(issued.subList(3, 4), new Lines(new BigDecimal("8150"),
                BigDecimal.ZERO, BigDecimal.ZERO, new BigDecimal("50"), new BigDecimal("8200")));
        inTransaction(scheduled.fixtures(), () -> invoices.settle(AGENT, scheduled.policy(), settlement,
                RefundReason.CANCELLATION, "Résiliation à la demande de l'assuré", Instant.now()));

        List<Invoice> dueByThird = scheduled.fixtures().as(() -> invoices.unpaidDueBy(issued.get(2).dueDate()));
        List<Invoice> dueByFar = scheduled.fixtures().as(() -> invoices.unpaidDueBy(LocalDate.of(2999, 1, 1)));

        assertThat(dueByThird).extracting(Invoice::id)
                .containsExactly(issued.get(1).id(), issued.get(2).id());
        assertThat(dueByFar).extracting(Invoice::id)
                .as("la première est payée, la quatrième annulée, le remboursement n'est pas une échéance")
                .containsExactly(issued.get(1).id(), issued.get(2).id())
                .doesNotContainAnyElementsOf(other.invoices().stream().map(Invoice::id).toList());
    }
}
