package com.skyrocket.core.billing;

import static com.skyrocket.core.billing.BillingFixtures.AGENT;
import static com.skyrocket.core.billing.BillingFixtures.ANY;
import static org.assertj.core.api.Assertions.assertThat;

import com.skyrocket.core.billing.internal.SimulatorGateway;
import com.skyrocket.core.messaging.internal.MemoryMessageBox;
import com.skyrocket.core.quote.Quote;
import com.skyrocket.core.quote.QuoteFixtures;
import com.skyrocket.core.quote.QuoteService;
import com.skyrocket.core.support.IntegrationTest;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** Application des notifications de l'opérateur : idempotence, verrou et anomalies (§5.4). */
class PaymentNotificationTest extends IntegrationTest {

    @Autowired
    PaymentService payments;

    @Autowired
    PaymentNotifications notifications;

    @Autowired
    QuoteService quotes;

    @Autowired
    MemoryMessageBox box;

    @Autowired
    SimulatorGateway simulator;

    static PaymentNotification success(PaymentRequest request, String transaction, BigDecimal amount) {
        return new PaymentNotification("simulator", "evt-" + UUID.randomUUID(), request.reference(), transaction,
                "SUCCESS", amount, request.currency(), Instant.now(), null, "NOTIFICATION", "{}");
    }

    static PaymentNotification failure(PaymentRequest request, String reason) {
        return new PaymentNotification("simulator", "evt-" + UUID.randomUUID(), request.reference(), null, "FAILED",
                request.amount(), request.currency(), Instant.now(), reason, "NOTIFICATION", "{}");
    }

    private record Paying(BillingFixtures fixtures, Quote quote, PaymentRequest request) {}

    private Paying paying() {
        BillingFixtures fixtures = BillingFixtures.withMerchant(quotes, box);
        Quote ready = fixtures.ready();
        PaymentRequest request = fixtures.as(() -> payments.request(AGENT, ready.id(), PaymentInput.mobile(fixtures.phone)));
        return new Paying(fixtures, ready, request);
    }

    private PaymentRequest reread(Paying paying) {
        return paying.fixtures().as(() -> payments.find(AGENT, paying.request().id()));
    }

    private static long count(List<String> actions, String prefix) {
        return actions.stream().filter(action -> action.startsWith(prefix)).count();
    }

    @Test
    void un_echec_garde_le_motif() {
        Paying paying = paying();

        assertThat(notifications.apply(failure(paying.request(), "Solde insuffisant")))
                .isEqualTo(PaymentNotifications.Outcome.APPLIED);

        PaymentRequest failed = reread(paying);
        assertThat(failed.status()).isEqualTo(PaymentStatus.FAILED);
        assertThat(failed.failureReason()).isEqualTo("Solde insuffisant");
        assertThat(failed.failedAt()).isNotNull();
        assertThat(QuoteFixtures.auditActions(paying.fixtures().tenant))
                .contains("payment.failed:" + paying.request().reference());
        assertThat(paying.fixtures().as(() -> payments.proposal(AGENT, paying.quote().id()))).isPresent();
    }

    @Test
    void une_confirmation_apres_annulation_ouvre_une_anomalie() {
        Paying paying = paying();
        paying.fixtures().as(() -> payments.cancel(AGENT, paying.request().id(), ANY));

        notifications.apply(success(paying.request(), "OM-TX-1", paying.request().amount()));

        PaymentRequest late = reread(paying);
        assertThat(late.status()).isEqualTo(PaymentStatus.CONFIRMED);
        assertThat(late.transactionId()).isEqualTo("OM-TX-1");
        assertThat(late.anomaly()).isEqualTo("LATE_CONFIRMATION");
        assertThat(QuoteFixtures.tasks(paying.fixtures().tenant))
                .contains("PAYMENT_ANOMALY OPEN - TENANT_ADMIN /souscription/devis/" + paying.quote().id());
        assertThat(QuoteFixtures.auditActions(paying.fixtures().tenant)).contains(
                "payment.confirmed:" + paying.request().reference(),
                "payment.anomaly:" + paying.request().reference());
    }

    @Test
    void un_second_paiement_du_meme_devis_ouvre_une_anomalie() {
        Paying paying = paying();
        notifications.apply(success(paying.request(), "OM-TX-1", paying.request().amount()));

        assertThat(notifications.apply(success(paying.request(), "OM-TX-2", paying.request().amount())))
                .isEqualTo(PaymentNotifications.Outcome.APPLIED);

        PaymentRequest confirmed = reread(paying);
        assertThat(confirmed.status()).isEqualTo(PaymentStatus.CONFIRMED);
        assertThat(confirmed.transactionId()).isEqualTo("OM-TX-1");
        assertThat(confirmed.anomaly()).isEqualTo("DOUBLE_PAYMENT");
        assertThat(QuoteFixtures.tasks(paying.fixtures().tenant))
                .filteredOn(task -> task.startsWith("PAYMENT_ANOMALY")).hasSize(1);
        assertThat(count(QuoteFixtures.auditActions(paying.fixtures().tenant), "payment.confirmed:")).isEqualTo(1);
    }

    @Test
    void un_montant_different_ne_confirme_pas() {
        Paying paying = paying();

        notifications.apply(success(paying.request(), "OM-TX-9",
                paying.request().amount().subtract(new BigDecimal("1000"))));

        PaymentRequest unchanged = reread(paying);
        assertThat(unchanged.status()).isEqualTo(PaymentStatus.PENDING);
        assertThat(unchanged.anomaly()).isEqualTo("AMOUNT_MISMATCH");
        assertThat(QuoteFixtures.tasks(paying.fixtures().tenant))
                .contains("PAYMENT_ANOMALY OPEN - TENANT_ADMIN /souscription/devis/" + paying.quote().id());
        List<String> actions = QuoteFixtures.auditActions(paying.fixtures().tenant);
        assertThat(actions).contains("payment.anomaly:" + paying.request().reference());
        assertThat(count(actions, "payment.confirmed:")).isZero();
    }

    @Test
    void notification_et_interrogation_simultanees_une_seule_confirmation() throws Exception {
        Paying paying = paying();
        simulator.confirm(paying.request().reference());
        String transaction = simulator.payment(paying.request().reference()).orElseThrow().transactionId();
        CountDownLatch start = new CountDownLatch(1);

        CompletableFuture<?> notified = CompletableFuture.runAsync(() -> {
            await(start);
            notifications.apply(success(paying.request(), transaction, paying.request().amount()));
        });
        CompletableFuture<?> checked = CompletableFuture.runAsync(() -> {
            await(start);
            paying.fixtures().as(() -> payments.check(AGENT, paying.request().id()));
        });
        start.countDown();
        CompletableFuture.allOf(notified, checked).get(30, TimeUnit.SECONDS);

        PaymentRequest confirmed = reread(paying);
        assertThat(confirmed.status()).isEqualTo(PaymentStatus.CONFIRMED);
        assertThat(confirmed.transactionId()).isEqualTo(transaction);
        assertThat(confirmed.anomaly()).isNull();
        assertThat(count(QuoteFixtures.auditActions(paying.fixtures().tenant), "payment.confirmed:")).isEqualTo(1);
        assertThat(QuoteFixtures.tasks(paying.fixtures().tenant)).noneMatch(task -> task.startsWith("PAYMENT_ANOMALY"));
    }

    private static void await(CountDownLatch latch) {
        try {
            latch.await();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }
}
