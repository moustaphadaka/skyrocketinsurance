package com.skyrocket.core.billing;

import static com.skyrocket.core.billing.BillingFixtures.ADMIN;
import static com.skyrocket.core.billing.BillingFixtures.AGENT;
import static com.skyrocket.core.billing.BillingFixtures.ANY;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

import com.skyrocket.core.billing.InvoiceSettlement.Lines;
import com.skyrocket.core.messaging.internal.MemoryMessageBox;
import com.skyrocket.core.policy.Policy;
import com.skyrocket.core.policy.PolicyService;
import com.skyrocket.core.quote.Quote;
import com.skyrocket.core.quote.QuoteFixtures;
import com.skyrocket.core.quote.QuoteService;
import com.skyrocket.core.support.IntegrationTest;
import com.skyrocket.core.support.OwnerDatabase;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.function.Supplier;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Quittance d'avenant (§5.6, §5.8) : une prime complémentaire est une prime émise, sans rang d'échéance, qui se paie
 * comme une échéance ; une ristourne est une quittance de remboursement d'origine ENDORSEMENT.
 */
class EndorsementInvoicesTest extends IntegrationTest {

    @Autowired
    Invoices invoices;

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

    private record Issued(BillingFixtures fixtures, Policy policy) {

        <T> T as(Supplier<T> work) {
            return fixtures.as(work);
        }
    }

    private Issued issued() {
        BillingFixtures fixtures = BillingFixtures.withInstalments(quotes, box, "ANNUEL");
        Quote ready = fixtures.ready(LocalDate.now(ZoneOffset.UTC));
        fixtures.as(() -> desk.current(AGENT).orElseGet(() -> desk.open(AGENT, BigDecimal.ZERO)));
        fixtures.as(() -> payments.request(AGENT, ready.id(),
                new PaymentInput("CASH", null, null, null, "Mamadou Diallo")));
        return new Issued(fixtures, fixtures.as(() -> policies.bind(AGENT, ready.id(), ANY)));
    }

    private Optional<Invoice> endorse(Issued issued, String total) {
        BigDecimal amount = new BigDecimal(total);
        Lines lines = new Lines(amount, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, amount);
        Policy policy = issued.policy();
        return issued.as(() -> transactions.execute(status -> invoices.issueEndorsement(AGENT, "POLICY", policy.id(),
                policy.number(), policy.partyId(), 2, policy.currency(), lines, LocalDate.now(ZoneOffset.UTC),
                Instant.now())));
    }

    @Test
    void une_prime_complementaire_se_paie_comme_une_echeance() {
        Issued issued = issued();
        Invoice premium = endorse(issued, "49500").orElseThrow();

        assertThat(premium.kind()).isEqualTo(InvoiceKind.PREMIUM);
        assertThat(premium.status()).isEqualTo(InvoiceStatus.ISSUED);
        assertThat(premium.endorsement()).isEqualTo(2);
        assertThat(premium.instalment()).isNull();
        assertThat(premium.total()).isEqualByComparingTo("49500");

        PaymentRequest paid = issued.as(() -> payments.request(AGENT,
                new PaymentInput("CASH", null, null, null, "Mamadou Diallo").forInvoice(premium.id())));

        assertThat(paid.status()).isEqualTo(PaymentStatus.CONFIRMED);
        assertThat(issued.as(() -> invoices.find(premium.id())).status()).isEqualTo(InvoiceStatus.PAID);
    }

    @Test
    void une_ristourne_ouvre_la_tache_de_remboursement() {
        Issued issued = issued();
        Invoice refund = endorse(issued, "-49500").orElseThrow();

        assertThat(refund.kind()).isEqualTo(InvoiceKind.REFUND);
        assertThat(refund.refundOf()).isEqualTo(RefundReason.ENDORSEMENT);
        assertThat(refund.endorsement()).isEqualTo(2);
        assertThat(refund.total()).isEqualByComparingTo("49500");
        assertThat(refund.netPremium()).isEqualByComparingTo("49500");
        assertThat(QuoteFixtures.tasks(issued.fixtures().tenant)).contains(
                "REFUND_PAYMENT OPEN - TENANT_ADMIN /souscription/contrats/" + issued.policy().id());

        Invoice refunded = issued.as(() -> invoices.recordRefund(ADMIN, refund.id(), ANY, "BANK_TRANSFER",
                "VIR-REMB-1", null, Instant.now()));
        assertThat(refunded.status()).isEqualTo(InvoiceStatus.REFUNDED);
    }

    @Test
    void une_difference_nulle_n_emet_rien() {
        assertThat(endorse(issued(), "0")).isEmpty();
    }

    @Test
    void une_prime_ne_porte_pas_echeance_et_avenant() {
        Issued issued = issued();
        Invoice premium = endorse(issued, "49500").orElseThrow();

        Throwable refused = catchThrowable(() -> OwnerDatabase.execute(
                "update billing.invoice set instalment = 1, instalments = 1 where id = '" + premium.id() + "'"));

        assertThat(refused).hasMessageContaining("invoice_kind_instalment_check");
    }
}
