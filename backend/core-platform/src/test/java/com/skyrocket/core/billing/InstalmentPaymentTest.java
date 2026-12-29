package com.skyrocket.core.billing;

import static com.skyrocket.core.billing.BillingFixtures.ADMIN;
import static com.skyrocket.core.billing.BillingFixtures.AGENT;
import static com.skyrocket.core.billing.BillingFixtures.ANY;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

import com.skyrocket.core.common.tenancy.TenantContext;
import com.skyrocket.core.messaging.internal.MemoryMessageBox;
import com.skyrocket.core.policy.CancellationReason;
import com.skyrocket.core.policy.Policy;
import com.skyrocket.core.policy.PolicyLifecycle;
import com.skyrocket.core.policy.PolicyService;
import com.skyrocket.core.quote.Quote;
import com.skyrocket.core.quote.QuoteFixtures;
import com.skyrocket.core.quote.QuoteService;
import com.skyrocket.core.support.IntegrationTest;
import com.skyrocket.kernel.error.BusinessException;
import com.skyrocket.kernel.error.ErrorCode;
import com.skyrocket.kernel.error.FieldViolation;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import java.util.function.Supplier;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.event.ApplicationEvents;
import org.springframework.test.context.event.RecordApplicationEvents;

/**
 * Encaissement d'une échéance (§5.8) : la demande de paiement a pour sujet la quittance, et sa confirmation — espèces,
 * virement validé, notification Orange Money — lettre la quittance.
 */
@RecordApplicationEvents
class InstalmentPaymentTest extends IntegrationTest {

    @Autowired
    PaymentService payments;

    @Autowired
    PaymentNotifications notifications;

    @Autowired
    PolicyService policies;

    @Autowired
    PolicyLifecycle lifecycle;

    @Autowired
    QuoteService quotes;

    @Autowired
    CashDesk desk;

    @Autowired
    MemoryMessageBox box;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    ApplicationEvents events;

    private record Issued(BillingFixtures fixtures, Policy policy) {

        <T> T as(Supplier<T> work) {
            return fixtures.as(work);
        }

        LocalDate start() {
            return policy.startsAt().atZone(ZoneOffset.UTC).toLocalDate();
        }
    }

    /** Contrat trimestriel émis dans dix jours, la première échéance payée en espèces, la caisse restant ouverte. */
    private Issued issued() {
        BillingFixtures fixtures = BillingFixtures.withInstalments(quotes, box, "TRIMESTRIEL");
        Quote ready = fixtures.ready(LocalDate.now(ZoneOffset.UTC).plusDays(10));
        fixtures.as(() -> desk.current(AGENT).orElseGet(() -> desk.open(AGENT, BigDecimal.ZERO)));
        fixtures.as(() -> payments.request(AGENT, ready.id(),
                new PaymentInput("CASH", null, null, null, "Mamadou Diallo")));
        return new Issued(fixtures, fixtures.as(() -> policies.bind(AGENT, ready.id(), ANY)));
    }

    private List<Invoice> invoicesOf(Issued issued) {
        return issued.as(() -> policies.invoices(AGENT, issued.policy().id()));
    }

    private Invoice invoice(Issued issued, UUID id) {
        return invoicesOf(issued).stream().filter(invoice -> invoice.id().equals(id)).findFirst().orElseThrow();
    }

    private static PaymentInput cash(UUID invoiceId) {
        return new PaymentInput("CASH", null, null, null, "Mamadou Diallo").forInvoice(invoiceId);
    }

    private static BusinessException refusal(Issued issued, Supplier<?> action) {
        Throwable thrown = catchThrowable(() -> issued.as(action));
        assertThat(thrown).isInstanceOf(BusinessException.class);
        return (BusinessException) thrown;
    }

    private long invoicePaid(UUID invoiceId) {
        return events.stream(InvoicePaid.class).filter(paid -> paid.invoiceId().equals(invoiceId)).count();
    }

    @Test
    void l_echeance_deux_se_paie_en_especes() {
        Issued issued = issued();
        Invoice second = invoicesOf(issued).get(1);

        PaymentRequest paid = issued.as(() -> payments.request(AGENT, cash(second.id())));

        assertThat(paid.subjectType()).isEqualTo("INVOICE");
        assertThat(paid.subjectId()).isEqualTo(second.id());
        assertThat(paid.subjectLabel()).isEqualTo(second.number());
        assertThat(paid.instalment()).isEqualTo(2);
        assertThat(paid.instalments()).isEqualTo(4);
        assertThat(paid.amount()).isEqualByComparingTo(second.total());
        assertThat(paid.status()).isEqualTo(PaymentStatus.CONFIRMED);
        Invoice lettered = invoice(issued, second.id());
        assertThat(lettered.status()).isEqualTo(InvoiceStatus.PAID);
        assertThat(lettered.paymentReference()).isEqualTo(paid.reference());
        assertThat(lettered.transactionId()).isEqualTo(paid.transactionId()).isEqualTo(paid.details().receiptNumber());
        assertThat(invoicePaid(second.id())).isEqualTo(1);
        assertThat(issued.as(() -> payments.listForInvoice(AGENT, second.id()))).extracting(PaymentRequest::id)
                .containsExactly(paid.id());
        assertThat(issued.as(() -> payments.invoiceProposal(AGENT, second.id()))).isEmpty();
    }

    @Test
    void le_virement_d_une_echeance_attend_le_valideur() {
        Issued issued = issued();
        Invoice second = invoicesOf(issued).get(1);

        PaymentService.Proposal proposal = issued.as(() -> payments.invoiceProposal(AGENT, second.id())).orElseThrow();
        assertThat(proposal.amount()).isEqualByComparingTo(second.total());
        assertThat(proposal.instalment()).isEqualTo(2);
        assertThat(proposal.instalments()).isEqualTo(4);
        assertThat(proposal.payerPhone()).isEqualTo(issued.fixtures().phone);

        PaymentRequest declared = issued.as(() -> payments.request(AGENT,
                new PaymentInput("BANK_TRANSFER", null, "VIR-ECH-2", null, null).forInvoice(second.id())));

        assertThat(declared.status()).isEqualTo(PaymentStatus.PENDING);
        assertThat(invoice(issued, second.id()).status()).isEqualTo(InvoiceStatus.ISSUED);
        assertThat(QuoteFixtures.tasks(issued.fixtures().tenant)).contains(
                "PAYMENT_VALIDATION OPEN - TENANT_ADMIN /souscription/contrats/" + issued.policy().id());

        issued.as(() -> payments.confirm(ADMIN, declared.id(), null, ANY));

        Invoice lettered = invoice(issued, second.id());
        assertThat(lettered.status()).isEqualTo(InvoiceStatus.PAID);
        assertThat(lettered.transactionId()).isEqualTo("VIR-ECH-2");
        assertThat(invoicePaid(second.id())).isEqualTo(1);
    }

    @Test
    void orange_money_lettre_a_la_notification() {
        Issued issued = issued();
        Invoice third = invoicesOf(issued).get(2);
        PaymentRequest pending = issued.as(() -> payments.request(AGENT,
                PaymentInput.mobile(issued.fixtures().phone).forInvoice(third.id())));
        assertThat(pending.status()).isEqualTo(PaymentStatus.PENDING);
        assertThat(invoice(issued, third.id()).status()).isEqualTo(InvoiceStatus.ISSUED);

        notifications.apply(PaymentNotificationTest.success(pending, "OM-ECH-3", pending.amount()));

        Invoice lettered = invoice(issued, third.id());
        assertThat(lettered.status()).isEqualTo(InvoiceStatus.PAID);
        assertThat(lettered.transactionId()).isEqualTo("OM-ECH-3");
        assertThat(invoicePaid(third.id())).isEqualTo(1);
    }

    @Test
    void une_echeance_payee_ou_annulee_ne_se_demande_plus() {
        Issued issued = issued();
        List<Invoice> schedule = invoicesOf(issued);

        assertThat(refusal(issued, () -> payments.request(AGENT, cash(schedule.getFirst().id()))).code())
                .isEqualTo(ErrorCode.INVALID_STATE_TRANSITION);
        assertThat(refusal(issued, () -> payments.request(AGENT,
                new PaymentInput("CASH", null, null, null, null, UUID.randomUUID(), schedule.get(1).id()))).violations())
                .extracting(FieldViolation::pointer).containsExactly("/invoiceId");
        assertThat(refusal(issued, () -> payments.request(AGENT,
                new PaymentInput("CASH", null, null, null, null))).violations())
                .extracting(FieldViolation::pointer).containsExactly("/quoteId");

        issued.as(() -> payments.request(AGENT,
                new PaymentInput("BANK_TRANSFER", null, "VIR-ECH-2", null, null).forInvoice(schedule.get(1).id())));
        assertThat(refusal(issued, () -> payments.request(AGENT, cash(schedule.get(1).id()))).code())
                .isEqualTo(ErrorCode.INVALID_STATE_TRANSITION);

        issued.as(() -> lifecycle.cancel(AGENT, issued.policy().id(), ANY, issued.start().plusDays(30),
                CancellationReason.VEHICLE_SOLD, null));
        List<Invoice> after = invoicesOf(issued);
        assertThat(after.get(2).status()).isEqualTo(InvoiceStatus.CANCELLED);
        assertThat(refusal(issued, () -> payments.request(AGENT, cash(after.get(2).id()))).code())
                .isEqualTo(ErrorCode.INVALID_STATE_TRANSITION);
        Invoice refund = after.stream().filter(invoice -> invoice.kind() == InvoiceKind.REFUND).findFirst()
                .orElseThrow();
        assertThat(refusal(issued, () -> payments.request(AGENT, cash(refund.id()))).code())
                .isEqualTo(ErrorCode.INVALID_STATE_TRANSITION);
        assertThat(issued.as(() -> payments.invoiceProposal(AGENT, refund.id()))).isEmpty();
    }

    @Test
    void une_confirmation_tardive_ne_paie_pas_une_quittance_annulee() {
        Issued issued = issued();
        Invoice third = invoicesOf(issued).get(2);
        PaymentRequest pending = issued.as(() -> payments.request(AGENT,
                PaymentInput.mobile(issued.fixtures().phone).forInvoice(third.id())));

        issued.as(() -> lifecycle.cancel(AGENT, issued.policy().id(), ANY, issued.start().plusDays(30),
                CancellationReason.VEHICLE_SOLD, null));
        assertThat(issued.as(() -> payments.find(AGENT, pending.id())).status()).isEqualTo(PaymentStatus.CANCELLED);

        notifications.apply(PaymentNotificationTest.success(pending, "OM-ECH-TARD", pending.amount()));

        PaymentRequest late = issued.as(() -> payments.find(AGENT, pending.id()));
        assertThat(late.status()).isEqualTo(PaymentStatus.CONFIRMED);
        assertThat(late.anomaly()).isEqualTo("LATE_CONFIRMATION");
        assertThat(invoice(issued, third.id()).status()).isEqualTo(InvoiceStatus.CANCELLED);
        assertThat(invoicePaid(third.id())).isZero();
        assertThat(QuoteFixtures.tasks(issued.fixtures().tenant)).contains(
                "PAYMENT_ANOMALY OPEN - TENANT_ADMIN /souscription/contrats/" + issued.policy().id());
    }

    @Test
    @ExtendWith(OutputCaptureExtension.class)
    void la_notification_client_du_devis_est_inchangee(CapturedOutput output) {
        Issued issued = issued();
        Invoice second = invoicesOf(issued).get(1);
        long before = confirmations(issued);

        issued.as(() -> payments.request(AGENT, cash(second.id())));

        assertThat(confirmations(issued)).isEqualTo(before).isEqualTo(1);
        assertThat(output.getAll()).doesNotContain("pour un devis introuvable");
    }

    private long confirmations(Issued issued) {
        return TenantContext.callAs(issued.fixtures().tenant, () -> jdbc.sql(
                        "select count(*) from messaging.message where template = 'PAYMENT_CONFIRMED'")
                .query(Long.class)
                .single());
    }
}
