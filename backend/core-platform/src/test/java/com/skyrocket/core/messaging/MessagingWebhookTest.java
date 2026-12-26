package com.skyrocket.core.messaging;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.skyrocket.core.common.tenancy.TenantContext;
import com.skyrocket.core.messaging.internal.MemoryMessageBox;
import com.skyrocket.core.messaging.internal.MessageRepository;
import com.skyrocket.core.support.IntegrationTest;
import com.skyrocket.core.support.OwnerDatabase;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.support.TransactionTemplate;

/** Accusés de réception des fournisseurs : vérification du webhook WhatsApp, signature, jeton Orange, statuts. */
class MessagingWebhookTest extends IntegrationTest {

    private static final String APP_SECRET = "secret-d-application-whatsapp-de-test";
    private static final String ORANGE_TOKEN = "jeton-des-accuses-orange-de-test";

    @Autowired
    MockMvc mvc;

    @Autowired
    MessageRepository repository;

    @Autowired
    MemoryMessageBox box;

    @Autowired
    TransactionTemplate tx;

    @Autowired
    JdbcClient jdbc;

    private UUID tenant;
    private String phone;

    @BeforeEach
    void tenant() {
        tenant = UUID.randomUUID();
        String code = "WHK-" + tenant.toString().substring(0, 8).toUpperCase(Locale.ROOT);
        OwnerDatabase.execute("insert into org.tenant (id, code, name) values ('%s', '%s', 'Assureur %s')"
                .formatted(tenant, code, code));
        phone = "+22462" + (1_000_000 + ThreadLocalRandom.current().nextInt(8_999_999));
    }

    /** Message déjà accepté par le fournisseur {@code provider} sous la référence {@code reference}. */
    private UUID sent(MessageChannel channel, String provider, String reference, String template) {
        Instant now = Instant.now().truncatedTo(ChronoUnit.MICROS);
        Map<String, String> params = template == null ? Map.of()
                : Map.of("amount", "165 000", "currency", "GNF", "reference", "DEV-2026-000042");
        return TenantContext.callAs(tenant, () -> tx.execute(status -> {
            UUID id = repository.insert(new MessageRepository.NewMessage(channel, phone, "Paiement reçu", "PAYMENT",
                    UUID.randomUUID(), null, template, template == null ? null : 1, "fr", params), null, now);
            repository.sent(id, provider, reference, 1, now, false);
            return id;
        }));
    }

    private MessageStatus statusOf(UUID id) {
        return TenantContext.callAs(tenant, () -> jdbc.sql("select status from messaging.message where id = :id")
                .param("id", id).query((rs, n) -> MessageStatus.valueOf(rs.getString(1))).single());
    }

    private static String whatsappStatus(String reference, String status) {
        return """
                {"object":"whatsapp_business_account","entry":[{"id":"102290129340398","changes":[{"field":"messages",
                 "value":{"messaging_product":"whatsapp","metadata":{"phone_number_id":"1234567890"},
                 "statuses":[{"id":"%s","status":"%s","timestamp":"1798200000","recipient_id":"224621000001"%s}]}}]}]}"""
                .formatted(reference, status, "failed".equals(status)
                        ? ",\"errors\":[{\"code\":131026,\"title\":\"Message undeliverable\"}]" : "");
    }

    private static String signature(String body) throws Exception {
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(APP_SECRET.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
        return "sha256=" + HexFormat.of().formatHex(mac.doFinal(body.getBytes(StandardCharsets.UTF_8)));
    }

    private void postWhatsApp(String body, String signature, int expected) throws Exception {
        mvc.perform(post("/webhooks/messaging/whatsapp").contentType(MediaType.APPLICATION_JSON)
                        .header("X-Hub-Signature-256", signature).content(body))
                .andExpect(status().is(expected));
    }

    @Test
    void la_verification_du_webhook_renvoie_le_defi() throws Exception {
        mvc.perform(get("/webhooks/messaging/whatsapp").param("hub.mode", "subscribe")
                        .param("hub.verify_token", "jeton-de-verification-de-test").param("hub.challenge", "1158201444"))
                .andExpect(status().isOk())
                .andExpect(content().string("1158201444"));
        mvc.perform(get("/webhooks/messaging/whatsapp").param("hub.mode", "subscribe")
                        .param("hub.verify_token", "mauvais-jeton").param("hub.challenge", "1158201444"))
                .andExpect(status().isForbidden());
    }

    @Test
    void un_accuse_signe_marque_le_message_remis_puis_lu() throws Exception {
        String reference = "wamid." + UUID.randomUUID();
        UUID id = sent(MessageChannel.WHATSAPP, "cloud", reference, null);

        String delivered = whatsappStatus(reference, "delivered");
        postWhatsApp(delivered, signature(delivered), 200);
        assertThat(statusOf(id)).isEqualTo(MessageStatus.DELIVERED);

        String read = whatsappStatus(reference, "read");
        postWhatsApp(read, signature(read), 200);
        assertThat(statusOf(id)).isEqualTo(MessageStatus.READ);
        Instant readAt = TenantContext.callAs(tenant, () -> jdbc.sql(
                        "select read_at from messaging.message where id = :id")
                .param("id", id).query(Instant.class).single());
        assertThat(readAt).isEqualTo(Instant.ofEpochSecond(1_798_200_000L));
    }

    @Test
    void une_signature_fausse_est_refusee() throws Exception {
        String reference = "wamid." + UUID.randomUUID();
        UUID id = sent(MessageChannel.WHATSAPP, "cloud", reference, null);
        String delivered = whatsappStatus(reference, "delivered");

        postWhatsApp(delivered, "sha256=" + "0".repeat(64), 401);
        postWhatsApp(delivered.replace("delivered", "read"), signature(delivered), 401);
        mvc.perform(post("/webhooks/messaging/whatsapp").contentType(MediaType.APPLICATION_JSON).content(delivered))
                .andExpect(status().isUnauthorized());
        assertThat(statusOf(id)).isEqualTo(MessageStatus.SENT);
    }

    @Test
    void l_accuse_orange_exige_le_jeton() throws Exception {
        String reference = "req-" + UUID.randomUUID();
        UUID id = sent(MessageChannel.SMS, "orange", reference, null);
        String body = """
                {"deliveryInfoNotification":{"callbackData":"skyrocket",
                 "deliveryInfo":{"address":"tel:%s","deliveryStatus":"DeliveredToTerminal"},
                 "resourceURL":"https://api.orange.com/smsmessaging/v1/outbound/tel%%3A%%2B2240000/requests/%s"}}"""
                .formatted(phone, reference);

        mvc.perform(post("/webhooks/messaging/orange-sms/mauvais-jeton").contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isNotFound());
        assertThat(statusOf(id)).isEqualTo(MessageStatus.SENT);

        mvc.perform(post("/webhooks/messaging/orange-sms/" + ORANGE_TOKEN).contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isNoContent());
        assertThat(statusOf(id)).isEqualTo(MessageStatus.DELIVERED);
    }

    @Test
    void un_statut_ne_recule_pas() throws Exception {
        String reference = "wamid." + UUID.randomUUID();
        UUID id = sent(MessageChannel.WHATSAPP, "cloud", reference, null);

        for (String next : List.of("read", "delivered", "sent", "failed")) {
            String body = whatsappStatus(reference, next);
            postWhatsApp(body, signature(body), 200);
            assertThat(statusOf(id)).as("après « %s »", next).isEqualTo(MessageStatus.READ);
        }
    }

    @Test
    void un_whatsapp_non_remis_bascule_en_sms() throws Exception {
        String reference = "wamid." + UUID.randomUUID();
        UUID id = sent(MessageChannel.WHATSAPP, "cloud", reference, "PAYMENT_CONFIRMED");

        String failed = whatsappStatus(reference, "failed");
        postWhatsApp(failed, signature(failed), 200);

        assertThat(statusOf(id)).isEqualTo(MessageStatus.FALLBACK);
        assertThat(box.to(phone)).singleElement().satisfies(stored -> {
            assertThat(stored.channel()).isEqualTo(MessageChannel.SMS);
            assertThat(stored.text()).isEqualTo("Paiement reçu");
        });
    }

    @Test
    void un_accuse_inconnu_est_accepte_sans_effet() throws Exception {
        String body = whatsappStatus("wamid.inconnu-" + UUID.randomUUID(), "delivered");
        postWhatsApp(body, signature(body), 200);
    }
}
