package com.skyrocket.core.billing;

import static com.skyrocket.core.billing.BillingFixtures.AGENT;
import static org.assertj.core.api.Assertions.assertThat;

import com.skyrocket.core.billing.internal.SimulatorGateway;
import com.skyrocket.core.messaging.internal.MemoryMessageBox;
import com.skyrocket.core.quote.Quote;
import com.skyrocket.core.quote.QuoteFixtures;
import com.skyrocket.core.quote.QuoteService;
import com.skyrocket.core.support.IntegrationTest;
import com.skyrocket.core.support.OwnerDatabase;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** Interrogation planifiée de l'opérateur, en secours des notifications perdues (§5.4). */
class PaymentPollerTest extends IntegrationTest {

    @Autowired
    PaymentService payments;

    @Autowired
    PaymentPoller poller;

    @Autowired
    PaymentRequestRepository repository;

    @Autowired
    QuoteService quotes;

    @Autowired
    MemoryMessageBox box;

    @Autowired
    SimulatorGateway simulator;

    private record Paying(BillingFixtures fixtures, PaymentRequest request) {}

    private Paying paying() {
        BillingFixtures fixtures = BillingFixtures.withMerchant(quotes, box);
        Quote ready = fixtures.ready();
        return new Paying(fixtures,
                fixtures.as(() -> payments.request(AGENT, ready.id(), PaymentInput.mobile(fixtures.phone))));
    }

    private static void due(PaymentRequest request) {
        OwnerDatabase.execute("update billing.payment_lookup set next_check_at = now() - interval '1 minute'"
                + " where reference = '" + request.reference() + "'");
    }

    @Test
    void l_interrogation_rattrape_une_notification_perdue() {
        Paying paying = paying();
        simulator.confirm(paying.request().reference());
        due(paying.request());

        poller.poll();

        PaymentRequest confirmed = paying.fixtures().as(() -> payments.find(AGENT, paying.request().id()));
        assertThat(confirmed.status()).isEqualTo(PaymentStatus.CONFIRMED);
        assertThat(confirmed.transactionId())
                .isEqualTo(simulator.payment(paying.request().reference()).orElseThrow().transactionId());
        assertThat(confirmed.lastCheckedAt()).isNotNull();
        assertThat(repository.lookup(paying.request().reference()).orElseThrow().open()).isFalse();
        assertThat(QuoteFixtures.auditActions(paying.fixtures().tenant))
                .contains("payment.confirmed:" + paying.request().reference());
    }

    @Test
    void une_demande_echue_sans_paiement_passe_expiree() {
        Paying paying = paying();
        BillingFixtures.expire(paying.request());
        due(paying.request());

        poller.poll();

        PaymentRequest expired = paying.fixtures().as(() -> payments.find(AGENT, paying.request().id()));
        assertThat(expired.status()).isEqualTo(PaymentStatus.EXPIRED);
        assertThat(expired.expiredAt()).isNotNull();
        assertThat(simulator.payment(paying.request().reference()).orElseThrow().state()).isEqualTo("CANCELLED");
        assertThat(repository.lookup(paying.request().reference()).orElseThrow().open()).isFalse();
        assertThat(QuoteFixtures.auditActions(paying.fixtures().tenant))
                .contains("payment.expired:" + paying.request().reference());
    }
}
