package com.skyrocket.core.billing;

import static com.skyrocket.core.billing.BillingFixtures.AGENT;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.skyrocket.core.billing.internal.SimulatorGateway;
import com.skyrocket.core.messaging.internal.MemoryMessageBox;
import com.skyrocket.core.quote.Quote;
import com.skyrocket.core.quote.QuoteFixtures;
import com.skyrocket.core.quote.QuoteService;
import com.skyrocket.core.support.IntegrationTest;
import com.skyrocket.core.support.OwnerDatabase;
import java.sql.Connection;
import java.sql.ResultSet;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/** Notifications de l'opérateur sur {@code POST /webhooks/payments/{provider}} : signature, rejeu, orphelines. */
class PaymentWebhookTest extends IntegrationTest {

    static final String SECRET = "secret-de-test-des-notifications-0123456789";

    @Autowired
    MockMvc mvc;

    @Autowired
    PaymentService payments;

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

    private static MockHttpServletRequestBuilder webhook(Map<String, String> headers, String body) {
        MockHttpServletRequestBuilder request = post("/webhooks/payments/simulator")
                .contentType(MediaType.APPLICATION_JSON)
                .content(body);
        headers.forEach(request::header);
        return request;
    }

    private static Map<String, String> signed(long timestamp, String body) {
        return Map.of("Skyrocket-Timestamp", Long.toString(timestamp),
                "Skyrocket-Signature", NotificationSignature.sign(SECRET, timestamp, body));
    }

    @Test
    void une_notification_signee_confirme_le_paiement() throws Exception {
        Paying paying = paying();
        SimulatorGateway.SignedNotification notification = simulator.confirm(paying.request().reference());

        mvc.perform(webhook(notification.headers(), notification.body())).andExpect(status().isNoContent());

        PaymentRequest confirmed = paying.fixtures().as(() -> payments.find(AGENT, paying.request().id()));
        assertThat(confirmed.status()).isEqualTo(PaymentStatus.CONFIRMED);
        assertThat(confirmed.transactionId())
                .isEqualTo(simulator.payment(paying.request().reference()).orElseThrow().transactionId());
        assertThat(confirmed.confirmedAt()).isNotNull();
        assertThat(QuoteFixtures.auditActions(paying.fixtures().tenant))
                .contains("payment.confirmed:" + paying.request().reference());
    }

    @Test
    void une_signature_fausse_ou_un_horodatage_ancien_rend_401() throws Exception {
        Paying paying = paying();
        SimulatorGateway.SignedNotification notification = simulator.confirm(paying.request().reference());
        String tampered = notification.body().replace("\"SUCCESS\"", "\"FAILED\"");
        long old = Instant.now().minusSeconds(600).getEpochSecond();

        mvc.perform(webhook(notification.headers(), tampered))
                .andExpect(status().isUnauthorized())
                .andExpect(content().contentTypeCompatibleWith("application/problem+json"));
        mvc.perform(webhook(signed(old, notification.body()), notification.body()))
                .andExpect(status().isUnauthorized());
        mvc.perform(webhook(Map.of(), notification.body())).andExpect(status().isUnauthorized());
        mvc.perform(post("/webhooks/payments/orange-money").contentType(MediaType.APPLICATION_JSON)
                        .content(notification.body()).headers(new org.springframework.http.HttpHeaders()))
                .andExpect(status().isNotFound());

        assertThat(paying.fixtures().as(() -> payments.find(AGENT, paying.request().id())).status())
                .isEqualTo(PaymentStatus.PENDING);
    }

    @Test
    void la_meme_notification_rejouee_ne_confirme_qu_une_fois() throws Exception {
        Paying paying = paying();
        SimulatorGateway.SignedNotification notification = simulator.confirm(paying.request().reference());

        mvc.perform(webhook(notification.headers(), notification.body())).andExpect(status().isNoContent());
        mvc.perform(webhook(notification.headers(), notification.body())).andExpect(status().isNoContent());

        assertThat(QuoteFixtures.auditActions(paying.fixtures().tenant))
                .filteredOn(action -> action.startsWith("payment.confirmed:")).hasSize(1);
    }

    @Test
    void une_reference_inconnue_est_gardee_comme_orpheline() throws Exception {
        String eventId = "evt-" + UUID.randomUUID();
        String body = """
                {"eventId":"%s","reference":"PAI-0000000000","transactionId":"OM-X","status":"SUCCESS",\
                "amount":1000,"currency":"GNF","occurredAt":"2027-01-10T10:00:00Z"}""".formatted(eventId);

        mvc.perform(webhook(signed(Instant.now().getEpochSecond(), body), body)).andExpect(status().isNoContent());

        try (Connection owner = OwnerDatabase.connect();
                ResultSet rs = owner.createStatement().executeQuery(
                        "select reference, payload from billing.orphan_notification where event_id = '" + eventId + "'")) {
            assertThat(rs.next()).isTrue();
            assertThat(rs.getString(1)).isEqualTo("PAI-0000000000");
            assertThat(rs.getString(2)).isEqualTo(body);
        }
    }
}
