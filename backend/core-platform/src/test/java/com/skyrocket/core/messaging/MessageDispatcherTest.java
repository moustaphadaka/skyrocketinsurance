package com.skyrocket.core.messaging;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.skyrocket.kernel.error.BusinessException;
import com.skyrocket.kernel.error.ErrorCode;
import com.skyrocket.core.common.tenancy.TenantContext;
import com.skyrocket.core.messaging.internal.MemoryMessageBox;
import com.skyrocket.core.messaging.internal.MemoryProvider;
import com.skyrocket.core.messaging.internal.MessageDispatcher;
import com.skyrocket.core.messaging.internal.ProviderCircuits;
import com.skyrocket.core.messaging.internal.QueuedMessages;
import com.skyrocket.core.support.IntegrationTest;
import com.skyrocket.core.support.OwnerDatabase;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.support.TransactionTemplate;

/** File d'envoi : envoi après validation, reprises, bascule WhatsApp → SMS et disjoncteur. */
class MessageDispatcherTest extends IntegrationTest {

    @Autowired
    OutboundMessages messages;

    @Autowired
    MemoryMessageBox box;

    @Autowired
    List<MemoryProvider> providers;

    @Autowired
    MessageDispatcher dispatcher;

    @Autowired
    ProviderCircuits circuits;

    @Autowired
    TransactionTemplate tx;

    @Autowired
    JdbcClient jdbc;

    private UUID tenant;
    private String phone;

    /** Ligne de la table des messages : canal, état, essais, message d'origine d'une bascule. */
    record Row(UUID id, MessageChannel channel, MessageStatus status, int attempts, UUID fallbackOf, String provider) {}

    @BeforeEach
    void tenant() {
        tenant = UUID.randomUUID();
        String code = "MSG-" + tenant.toString().substring(0, 8).toUpperCase(java.util.Locale.ROOT);
        OwnerDatabase.execute("insert into org.tenant (id, code, name) values ('%s', '%s', 'Assureur %s')"
                .formatted(tenant, code, code));
        phone = "+22462" + (1_000_000 + ThreadLocalRandom.current().nextInt(8_999_999));
        circuits.reset();
    }

    @AfterEach
    void providersBack() {
        providers.forEach(provider -> provider.failNext(0));
        circuits.reset();
    }

    private MemoryProvider provider(MessageChannel channel) {
        return providers.stream().filter(provider -> provider.channel() == channel).findFirst().orElseThrow();
    }

    private OutboundMessage message(MessageChannel channel) {
        return new OutboundMessage(channel, phone, "Bonjour de SkyRocket", "TEST", UUID.randomUUID());
    }

    /** Envoi dans une transaction du locataire, validée sauf si {@code rollback}. */
    private void sendInTransaction(OutboundMessage message, boolean rollback) {
        TenantContext.callAs(tenant, () -> tx.execute(status -> {
            messages.send(message);
            assertThat(box.to(phone)).as("rien ne part avant la validation").isEmpty();
            if (rollback) {
                status.setRollbackOnly();
            }
            return null;
        }));
    }

    private List<Row> rows() {
        return TenantContext.callAs(tenant, () -> jdbc.sql("""
                        select id, channel, status, attempts, fallback_of, provider from messaging.message
                        where recipient = :recipient order by created_at, id""")
                .param("recipient", phone)
                .query((rs, n) -> new Row(rs.getObject("id", UUID.class), MessageChannel.valueOf(rs.getString("channel")),
                        MessageStatus.valueOf(rs.getString("status")), rs.getInt("attempts"),
                        rs.getObject("fallback_of", UUID.class), rs.getString("provider")))
                .list());
    }

    private static Instant later(Duration duration) {
        return Instant.now().plus(duration).truncatedTo(ChronoUnit.MICROS);
    }

    @Test
    void un_message_part_apres_la_validation() {
        sendInTransaction(message(MessageChannel.WHATSAPP), false);

        assertThat(box.to(phone)).singleElement().satisfies(stored -> {
            assertThat(stored.channel()).isEqualTo(MessageChannel.WHATSAPP);
            assertThat(stored.text()).isEqualTo("Bonjour de SkyRocket");
        });
        assertThat(rows()).singleElement().satisfies(row -> {
            assertThat(row.status()).isEqualTo(MessageStatus.SENT);
            assertThat(row.provider()).isEqualTo("memory");
            assertThat(row.attempts()).isEqualTo(1);
        });
    }

    @Test
    void rien_ne_part_si_la_transaction_est_annulee() {
        sendInTransaction(message(MessageChannel.SMS), true);

        assertThat(box.to(phone)).isEmpty();
        assertThat(rows()).isEmpty();
    }

    @Test
    void un_echec_est_repris_plus_tard() {
        provider(MessageChannel.SMS).failNext(1);
        sendInTransaction(message(MessageChannel.SMS), false);

        assertThat(box.to(phone)).isEmpty();
        assertThat(rows()).singleElement().satisfies(row -> {
            assertThat(row.status()).isEqualTo(MessageStatus.QUEUED);
            assertThat(row.attempts()).isEqualTo(1);
        });

        dispatcher.runOnce(later(Duration.ofSeconds(10)));
        assertThat(box.to(phone)).as("pas avant l'échéance de la reprise").isEmpty();

        dispatcher.runOnce(later(Duration.ofSeconds(31)));
        assertThat(box.to(phone)).hasSize(1);
        assertThat(rows()).singleElement().satisfies(row -> {
            assertThat(row.status()).isEqualTo(MessageStatus.SENT);
            assertThat(row.attempts()).isEqualTo(2);
        });
    }

    @Test
    void un_whatsapp_en_echec_final_bascule_en_sms() {
        provider(MessageChannel.WHATSAPP).failNext(100);
        sendInTransaction(message(MessageChannel.WHATSAPP), false);
        for (int hour = 1; hour <= 4; hour++) {
            circuits.reset();
            dispatcher.runOnce(later(Duration.ofHours(hour)));
        }

        List<Row> rows = rows();
        assertThat(rows).hasSize(2);
        assertThat(rows.get(0).channel()).isEqualTo(MessageChannel.WHATSAPP);
        assertThat(rows.get(0).status()).isEqualTo(MessageStatus.FALLBACK);
        assertThat(rows.get(0).attempts()).isEqualTo(5);
        assertThat(rows.get(1).channel()).isEqualTo(MessageChannel.SMS);
        assertThat(rows.get(1).status()).isEqualTo(MessageStatus.SENT);
        assertThat(rows.get(1).fallbackOf()).isEqualTo(rows.get(0).id());
        assertThat(box.to(phone)).singleElement()
                .satisfies(stored -> assertThat(stored.channel()).isEqualTo(MessageChannel.SMS));
    }

    @Test
    void un_echec_definitif_n_est_pas_repris() {
        provider(MessageChannel.SMS).failNext(1, true);
        sendInTransaction(message(MessageChannel.SMS), false);

        assertThat(rows()).singleElement().satisfies(row -> {
            assertThat(row.status()).isEqualTo(MessageStatus.FAILED);
            assertThat(row.attempts()).isEqualTo(1);
        });
        assertThat(circuits.isOpen("memory:SMS", Instant.now())).isFalse();
    }

    @Test
    void un_whatsapp_refuse_definitivement_bascule_aussitot_en_sms() {
        provider(MessageChannel.WHATSAPP).failNext(1, true);
        sendInTransaction(message(MessageChannel.WHATSAPP), false);

        assertThat(rows()).extracting(Row::channel, Row::status, Row::attempts).containsExactly(
                org.assertj.core.groups.Tuple.tuple(MessageChannel.WHATSAPP, MessageStatus.FALLBACK, 1),
                org.assertj.core.groups.Tuple.tuple(MessageChannel.SMS, MessageStatus.SENT, 1));
    }

    @Test
    void le_disjoncteur_ouvert_bascule_sans_attendre() {
        MemoryProvider whatsapp = provider(MessageChannel.WHATSAPP);
        for (int i = 0; i < ProviderCircuits.THRESHOLD; i++) {
            circuits.failure(whatsapp.name() + ":" + whatsapp.channel(), Instant.now());
        }

        sendInTransaction(message(MessageChannel.WHATSAPP), false);

        List<Row> rows = rows();
        assertThat(rows).extracting(Row::channel, Row::status).containsExactly(
                org.assertj.core.groups.Tuple.tuple(MessageChannel.WHATSAPP, MessageStatus.FALLBACK),
                org.assertj.core.groups.Tuple.tuple(MessageChannel.SMS, MessageStatus.SENT));
        assertThat(rows.get(0).attempts()).as("WhatsApp n'est pas sollicité").isZero();
    }

    @Test
    void le_code_d_acceptation_est_expurge_apres_l_envoi() {
        UUID party = UUID.randomUUID();
        TenantContext.callAs(tenant, () -> tx.execute(status -> {
            messages.send(new TemplatedMessage("QUOTE_ACCEPTANCE_CODE", "en", java.util.Map.of("code", "482913",
                    "reference", "DEV-2026-000042", "total", "165,000", "currency", "GNF", "minutes", "10"),
                    MessageChannel.SMS, phone, "QUOTE_ACCEPTANCE", UUID.randomUUID(), party));
            return null;
        }));

        assertThat(box.to(phone)).singleElement()
                .satisfies(stored -> assertThat(stored.text()).startsWith("SkyRocket: your code 482913 accepts"));
        record Stored(String text, String params, String template, int version, String language, UUID party) {}
        Stored stored = TenantContext.callAs(tenant, () -> jdbc.sql("""
                        select text, params::text as params, template, template_version, language, party_id
                        from messaging.message where recipient = :recipient""")
                .param("recipient", phone)
                .query((rs, n) -> new Stored(rs.getString("text"), rs.getString("params"), rs.getString("template"),
                        rs.getInt("template_version"), rs.getString("language"), rs.getObject("party_id", UUID.class)))
                .single());
        assertThat(stored.text()).isEqualTo("••••••");
        assertThat(stored.params()).isEqualTo("{}");
        assertThat(stored).extracting(Stored::template, Stored::version, Stored::language, Stored::party)
                .containsExactly("QUOTE_ACCEPTANCE_CODE", 1, "en", party);
    }

    @Test
    void un_modele_non_sensible_garde_son_texte_et_ses_parametres() {
        TenantContext.callAs(tenant, () -> tx.execute(status -> {
            messages.send(new TemplatedMessage("PAYMENT_CONFIRMED", "fr", java.util.Map.of("amount", "165 000",
                    "currency", "GNF", "reference", "DEV-2026-000042"), MessageChannel.SMS, phone, "PAYMENT",
                    UUID.randomUUID(), null));
            return null;
        }));

        String text = TenantContext.callAs(tenant, () -> jdbc.sql(
                        "select text from messaging.message where recipient = :recipient")
                .param("recipient", phone).query(String.class).single());
        assertThat(text).isEqualTo(box.to(phone).getFirst().text()).contains("165 000 GNF");
    }

    @Test
    void sans_fournisseur_le_canal_est_indisponible() {
        QueuedMessages none = new QueuedMessages(List.of(), null, null, null);

        assertThatThrownBy(() -> none.send(message(MessageChannel.SMS)))
                .isInstanceOfSatisfying(BusinessException.class,
                        error -> assertThat(error.code()).isEqualTo(ErrorCode.MESSAGING_UNAVAILABLE));
    }
}
