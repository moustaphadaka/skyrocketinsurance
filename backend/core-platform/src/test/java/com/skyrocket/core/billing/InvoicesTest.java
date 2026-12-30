package com.skyrocket.core.billing;

import static com.skyrocket.core.billing.BillingFixtures.ADMIN;
import static com.skyrocket.core.billing.BillingFixtures.AGENT;
import static com.skyrocket.core.billing.BillingFixtures.ANY;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

import com.skyrocket.core.audit.AuditEntry;
import com.skyrocket.core.audit.AuditTrail;
import com.skyrocket.core.billing.InvoiceSettlement.Lines;
import com.skyrocket.core.billing.InvoiceSettlement.Settlement;
import com.skyrocket.core.common.web.CursorPage;
import com.skyrocket.core.messaging.internal.MemoryMessageBox;
import com.skyrocket.core.product.SalePrice.SaleInstalment;
import com.skyrocket.core.quote.Quote;
import com.skyrocket.core.quote.QuoteFixtures;
import com.skyrocket.core.quote.QuoteService;
import com.skyrocket.core.support.IntegrationTest;
import com.skyrocket.kernel.error.BusinessException;
import com.skyrocket.kernel.error.ErrorCode;
import com.skyrocket.kernel.error.FieldViolation;
import com.skyrocket.kernel.error.LocalizedMessage;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import java.util.function.LongConsumer;
import java.util.function.Supplier;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.event.ApplicationEvents;
import org.springframework.test.context.event.RecordApplicationEvents;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Quittances (§5.8) : échéancier émis à l'émission du contrat, échéances annulées et remboursement émis par une
 * résiliation ou une annulation, remboursement effectué enregistré une fois par l'administrateur.
 */
@RecordApplicationEvents
class InvoicesTest extends IntegrationTest {

    private static final String REASON = "Résiliation à la demande de l'assuré";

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
    AuditTrail audit;

    @Autowired
    TransactionTemplate transactions;

    @Autowired
    ApplicationEvents events;

    /** Contrat fictif dont l'échéancier trimestriel est émis, la première échéance payée en espèces. */
    private record Scheduled(BillingFixtures fixtures, Quote quote, PaymentRequest first, UUID policy,
            List<Invoice> invoices) {}

    private Scheduled scheduled() {
        BillingFixtures fixtures = BillingFixtures.withInstalments(quotes, box, "TRIMESTRIEL");
        Quote ready = fixtures.ready();
        fixtures.as(() -> desk.current(AGENT).orElseGet(() -> desk.open(AGENT, BigDecimal.ZERO)));
        PaymentRequest first = fixtures.as(() -> payments.request(AGENT, ready.id(),
                new PaymentInput("CASH", null, null, null, "Mamadou Diallo")));
        UUID policy = UUID.randomUUID();
        List<Invoice> issued = inTransaction(fixtures, () -> invoices.issueSchedule("POLICY", policy, "POL-TEST-000001",
                fixtures.party, ready.price(), ready.effectiveDate(), first, Instant.now(), "agent"));
        return new Scheduled(fixtures, ready, first, policy, issued);
    }

    /** Résiliation qui annule les échéances 3 et 4 et rembourse 8 200 GNF. */
    private Invoice settled(Scheduled scheduled) {
        Settlement settlement = new Settlement(scheduled.invoices().subList(2, 4), new Lines(new BigDecimal("8150"),
                BigDecimal.ZERO, BigDecimal.ZERO, new BigDecimal("50"), new BigDecimal("8200")));
        return inTransaction(scheduled.fixtures(), () -> invoices.settle(AGENT, scheduled.policy(), settlement,
                RefundReason.CANCELLATION, REASON, Instant.now())).orElseThrow();
    }

    private <T> T inTransaction(BillingFixtures fixtures, Supplier<T> work) {
        return fixtures.as(() -> transactions.execute(status -> work.get()));
    }

    private static BusinessException refusal(BillingFixtures fixtures, Supplier<?> action) {
        Throwable thrown = catchThrowable(() -> fixtures.as(action));
        assertThat(thrown).isInstanceOf(BusinessException.class);
        return (BusinessException) thrown;
    }

    private static int sequence(Invoice invoice) {
        return Integer.parseInt(invoice.number().substring(invoice.number().lastIndexOf('-') + 1));
    }

    @Test
    void l_echeancier_trimestriel_donne_quatre_quittances() {
        Scheduled scheduled = scheduled();
        List<SaleInstalment> schedule = scheduled.quote().price().schedule();
        assertThat(schedule).hasSize(4);

        List<Invoice> stored = scheduled.fixtures().as(() -> invoices.forSubject("POLICY", scheduled.policy()));

        assertThat(stored).isEqualTo(scheduled.invoices());
        assertThat(stored).extracting(Invoice::instalment).containsExactly(1, 2, 3, 4);
        assertThat(stored).allSatisfy(invoice -> {
            assertThat(invoice.kind()).isEqualTo(InvoiceKind.PREMIUM);
            assertThat(invoice.instalments()).isEqualTo(4);
            assertThat(invoice.partyId()).isEqualTo(scheduled.fixtures().party);
            assertThat(invoice.subjectLabel()).isEqualTo("POL-TEST-000001");
            SaleInstalment due = schedule.get(invoice.instalment() - 1);
            assertThat(invoice.dueDate()).isEqualTo(due.dueDate());
            assertThat(invoice.netPremium()).isEqualByComparingTo(due.netPremium());
            assertThat(invoice.total()).isEqualByComparingTo(due.amount());
            assertThat(sequence(invoice)).isEqualTo(sequence(stored.getFirst()) + invoice.instalment() - 1);
        });
        Invoice first = stored.getFirst();
        assertThat(first.status()).isEqualTo(InvoiceStatus.PAID);
        assertThat(first.paymentRequestId()).isEqualTo(scheduled.first().id());
        assertThat(first.paidAt()).isEqualTo(scheduled.first().confirmedAt());
        assertThat(stored.subList(1, 4)).allSatisfy(invoice -> {
            assertThat(invoice.status()).isEqualTo(InvoiceStatus.ISSUED);
            assertThat(invoice.paymentRequestId()).isNull();
            assertThat(invoice.paidAt()).isNull();
        });
    }

    @Test
    void le_reglement_annule_et_emet_le_remboursement() {
        Scheduled scheduled = scheduled();
        BillingFixtures fixtures = scheduled.fixtures();
        PaymentRequest pending = fixtures.transferFor(payments, scheduled.invoices().get(2), false);

        Invoice refund = settled(scheduled);

        List<Invoice> stored = fixtures.as(() -> invoices.forSubject("POLICY", scheduled.policy()));
        assertThat(stored).extracting(Invoice::status).containsExactly(InvoiceStatus.PAID, InvoiceStatus.ISSUED,
                InvoiceStatus.CANCELLED, InvoiceStatus.CANCELLED, InvoiceStatus.ISSUED);
        assertThat(stored.subList(2, 4)).allSatisfy(invoice -> {
            assertThat(invoice.cancelledBy()).isEqualTo("agent");
            assertThat(invoice.cancelReason()).isEqualTo(REASON);
            assertThat(invoice.cancelledAt()).isNotNull();
        });
        assertThat(stored.getLast()).isEqualTo(refund);
        assertThat(refund.kind()).isEqualTo(InvoiceKind.REFUND);
        assertThat(refund.status()).isEqualTo(InvoiceStatus.ISSUED);
        assertThat(refund.refundOf()).isEqualTo(RefundReason.CANCELLATION);
        assertThat(refund.instalment()).isNull();
        assertThat(refund.instalments()).isNull();
        assertThat(refund.partyId()).isEqualTo(fixtures.party);
        assertThat(refund.netPremium()).isEqualByComparingTo("8150");
        assertThat(refund.rounding()).isEqualByComparingTo("50");
        assertThat(refund.total()).isEqualByComparingTo("8200");
        assertThat(refund.dueDate()).isEqualTo(LocalDate.now(ZoneOffset.UTC));
        assertThat(QuoteFixtures.tasks(fixtures.tenant)).contains(
                "REFUND_PAYMENT OPEN - TENANT_ADMIN /souscription/contrats/" + scheduled.policy());
        assertThat(fixtures.as(() -> payments.find(ADMIN, pending.id())).status()).isEqualTo(PaymentStatus.CANCELLED);
        List<AuditEntry> history = fixtures.as(() -> transactions.execute(status -> audit.entriesFor("INVOICE",
                stored.get(2).id(), CursorPage.Request.of(null, 200, 200, 200))));
        assertThat(history).extracting(AuditEntry::action).containsExactly("invoice.cancelled");
    }

    @Test
    void le_remboursement_s_enregistre_une_fois() {
        Scheduled scheduled = scheduled();
        BillingFixtures fixtures = scheduled.fixtures();
        Invoice refund = settled(scheduled);
        LongConsumer stale = version -> {
            throw new BusinessException(ErrorCode.PRECONDITION_FAILED, LocalizedMessage.of("Version périmée.",
                    "Stale version."));
        };

        assertThat(refusal(fixtures, () -> invoices.recordRefund(AGENT, refund.id(), ANY, "BANK_TRANSFER",
                "VIR-REMB-1", null, Instant.now())).code()).isEqualTo(ErrorCode.ACCESS_DENIED);
        assertThat(refusal(fixtures, () -> invoices.recordRefund(ADMIN, refund.id(), ANY, "CASH", "ESP-1", null,
                Instant.now())).violations()).extracting(FieldViolation::pointer).containsExactly("/method");
        assertThat(refusal(fixtures, () -> invoices.recordRefund(ADMIN, refund.id(), ANY, "BANK_TRANSFER", " ", null,
                Instant.now())).violations()).extracting(FieldViolation::pointer).containsExactly("/reference");
        assertThat(refusal(fixtures, () -> invoices.recordRefund(ADMIN, refund.id(), stale, "BANK_TRANSFER",
                "VIR-REMB-1", null, Instant.now())).code()).isEqualTo(ErrorCode.PRECONDITION_FAILED);

        Invoice refunded = fixtures.as(() -> invoices.recordRefund(ADMIN, refund.id(), ANY, "BANK_TRANSFER",
                "VIR-REMB-1", "Virement Ecobank du 29/12", Instant.now()));

        assertThat(refunded.status()).isEqualTo(InvoiceStatus.REFUNDED);
        assertThat(refunded.refundMethod()).isEqualTo("BANK_TRANSFER");
        assertThat(refunded.refundReference()).isEqualTo("VIR-REMB-1");
        assertThat(refunded.refundedBy()).isEqualTo("adm");
        assertThat(refunded.refundedAt()).isNotNull();
        assertThat(refunded.version()).isEqualTo(refund.version() + 1);
        List<AuditEntry> history = fixtures.as(() -> transactions.execute(status -> audit.entriesFor("INVOICE",
                refund.id(), CursorPage.Request.of(null, 200, 200, 200))));
        assertThat(history).extracting(AuditEntry::action).containsExactly("invoice.refund_issued",
                "invoice.refunded");
        assertThat(QuoteFixtures.tasks(fixtures.tenant)).contains(
                "REFUND_PAYMENT COMPLETED REFUNDED TENANT_ADMIN /souscription/contrats/" + scheduled.policy());
        assertThat(events.stream(InvoiceRefunded.class))
                .containsExactly(new InvoiceRefunded(refund.id(), scheduled.policy(), refund.number()));
        assertThat(refusal(fixtures, () -> invoices.recordRefund(ADMIN, refund.id(), ANY, "BANK_TRANSFER",
                "VIR-REMB-2", null, Instant.now())).code()).isEqualTo(ErrorCode.INVALID_STATE_TRANSITION);
    }

    @Test
    void l_echeance_se_lettre_sur_son_paiement() {
        Scheduled scheduled = scheduled();
        BillingFixtures fixtures = scheduled.fixtures();
        Invoice second = scheduled.invoices().get(1);
        PaymentRequest transfer = fixtures.transferFor(payments, second, true);

        Invoice paid = inTransaction(fixtures, () -> invoices.markPaid(transfer, Instant.now()));

        assertThat(paid.status()).isEqualTo(InvoiceStatus.PAID);
        assertThat(paid.paymentRequestId()).isEqualTo(transfer.id());
        assertThat(paid.paymentReference()).isEqualTo(transfer.reference());
        assertThat(paid.paymentMethod()).isEqualTo("BANK_TRANSFER");
        assertThat(paid.transactionId()).isEqualTo(transfer.transactionId());
        assertThat(paid.paidAt()).isEqualTo(transfer.confirmedAt());
        assertThat(events.stream(InvoicePaid.class))
                .containsExactly(new InvoicePaid(second.id(), scheduled.policy(), second.number(), 2, 1));
        Throwable twice = catchThrowable(() -> inTransaction(fixtures, () -> invoices.markPaid(transfer, Instant.now())));
        assertThat(twice).isInstanceOf(BusinessException.class);
        assertThat(((BusinessException) twice).code()).isEqualTo(ErrorCode.INVALID_STATE_TRANSITION);
    }

    @Test
    void une_prime_ne_se_rembourse_pas() {
        Scheduled scheduled = scheduled();
        Invoice second = scheduled.invoices().get(1);

        assertThat(refusal(scheduled.fixtures(), () -> invoices.recordRefund(ADMIN, second.id(), ANY, "BANK_TRANSFER",
                "VIR-REMB-1", null, Instant.now())).code()).isEqualTo(ErrorCode.INVALID_STATE_TRANSITION);
    }
}
