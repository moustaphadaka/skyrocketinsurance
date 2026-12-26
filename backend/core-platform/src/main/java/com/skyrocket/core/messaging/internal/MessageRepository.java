package com.skyrocket.core.messaging.internal;

import com.skyrocket.core.common.tenancy.TenantContext;
import com.skyrocket.core.messaging.MessageChannel;
import com.skyrocket.core.messaging.MessageHistory;
import com.skyrocket.core.messaging.MessageStatus;
import com.skyrocket.core.messaging.OutboundMessage;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

/** Messages sortants (sous RLS) et file d'envoi (hors RLS) ; les instants sont fournis par l'appelant. */
public class MessageRepository {

    /** Message à enfiler : texte rendu et, s'il vient d'un modèle, son code, sa version, sa langue et ses paramètres. */
    public record NewMessage(MessageChannel channel, String recipient, String text, String purpose, UUID subjectId,
            UUID partyId, String template, Integer templateVersion, String language, Map<String, String> params) {

        public NewMessage {
            params = params == null ? Map.of() : Map.copyOf(params);
        }

        static NewMessage of(OutboundMessage message) {
            return new NewMessage(message.channel(), message.recipient(), message.text(), message.purpose(),
                    message.subjectId(), null, null, null, null, Map.of());
        }

        /** Le même message sur un autre canal. */
        NewMessage on(MessageChannel other) {
            return new NewMessage(other, recipient, text, purpose, subjectId, partyId, template, templateVersion,
                    language, params);
        }
    }

    /** Message en file, tel que le répartiteur le lit. */
    public record Stored(UUID id, UUID tenantId, NewMessage message, MessageStatus status, int attempts) {

        public MessageChannel channel() {
            return message.channel();
        }
    }

    /** Message dû de la file : identifiant et locataire. */
    public record Due(UUID messageId, UUID tenantId) {}

    /** Message désigné par la référence d'un fournisseur : locataire et identifiant. */
    public record Reference(UUID tenantId, UUID messageId) {}

    private static final String COLUMNS = "id, tenant_id, channel, recipient, text, purpose, subject_id, party_id, "
            + "template, template_version, language, params::text as params, status, attempts";
    private static final String REDACTED = "••••••";
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final TypeReference<Map<String, String>> PARAMS = new TypeReference<>() {};

    private final JdbcClient jdbc;

    public MessageRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** Enregistre le message en file et l'enfile, dû à {@code now} ; rend son identifiant. */
    public UUID insert(NewMessage message, UUID fallbackOf, Instant now) {
        UUID tenant = TenantContext.require();
        UUID id = jdbc.sql("""
                        insert into messaging.message (tenant_id, channel, recipient, text, purpose, subject_id,
                          party_id, template, template_version, language, params, status, fallback_of, created_at)
                        values (:tenant, :channel, :recipient, :text, :purpose, :subject, :party, :template, :version,
                          :language, cast(:params as jsonb), 'QUEUED', :fallbackOf, :now)
                        returning id""")
                .param("tenant", tenant)
                .param("channel", message.channel().name())
                .param("recipient", message.recipient())
                .param("text", message.text())
                .param("purpose", message.purpose())
                .param("subject", message.subjectId())
                .param("party", message.partyId())
                .param("template", message.template())
                .param("version", message.templateVersion())
                .param("language", message.language())
                .param("params", JSON.writeValueAsString(message.params()))
                .param("fallbackOf", fallbackOf)
                .param("now", java.sql.Timestamp.from(now))
                .query(UUID.class)
                .single();
        jdbc.sql("insert into messaging.message_queue (message_id, tenant_id, next_attempt_at) values (:id, :tenant, :now)")
                .param("id", id)
                .param("tenant", tenant)
                .param("now", java.sql.Timestamp.from(now))
                .update();
        return id;
    }

    /** Messages dus à {@code now} et libres, tous locataires confondus, les plus anciens d'abord. */
    public List<Due> due(Instant now, int max) {
        return jdbc.sql("""
                        select message_id, tenant_id from messaging.message_queue
                        where next_attempt_at <= :now and (leased_until is null or leased_until <= :now)
                        order by next_attempt_at limit :max""")
                .param("now", java.sql.Timestamp.from(now))
                .param("max", max)
                .query((rs, n) -> new Due(rs.getObject("message_id", UUID.class), rs.getObject("tenant_id", UUID.class)))
                .list();
    }

    /** Prend le message pour un envoi jusqu'à {@code until}, s'il est dû et libre ; faux sinon. */
    public boolean lease(UUID id, Instant now, Instant until) {
        return jdbc.sql("""
                        update messaging.message_queue set leased_until = :until
                        where message_id = :id and next_attempt_at <= :now
                          and (leased_until is null or leased_until <= :now)""")
                .param("id", id)
                .param("now", java.sql.Timestamp.from(now))
                .param("until", java.sql.Timestamp.from(until))
                .update() == 1;
    }

    public Optional<Stored> find(UUID id) {
        return jdbc.sql("select " + COLUMNS + " from messaging.message where id = :id")
                .param("id", id)
                .query(MessageRepository::stored)
                .optional();
    }

    /** Le message, verrouillé jusqu'à la fin de la transaction. */
    public Optional<Stored> findForUpdate(UUID id) {
        return jdbc.sql("select " + COLUMNS + " from messaging.message where id = :id for update")
                .param("id", id)
                .query(MessageRepository::stored)
                .optional();
    }

    /** Message de cette référence du fournisseur, tous locataires confondus (les accusés arrivent sans locataire). */
    public Optional<Reference> reference(String provider, String reference) {
        return jdbc.sql("""
                        select tenant_id, message_id from messaging.provider_reference
                        where provider = :provider and provider_ref = :reference""")
                .param("provider", provider)
                .param("reference", reference)
                .query((rs, n) -> new Reference(rs.getObject("tenant_id", UUID.class), rs.getObject("message_id", UUID.class)))
                .optional();
    }

    /**
     * Fait avancer l'état d'un message accepté, sans jamais reculer : remis puis lu depuis envoyé, échoué depuis
     * envoyé seulement ; rend vrai si l'état a changé.
     */
    public boolean advance(UUID id, MessageStatus to, Instant at, String error) {
        String from = switch (to) {
            case DELIVERED -> "'SENT'";
            case READ -> "'SENT', 'DELIVERED'";
            case FAILED -> "'SENT'";
            default -> null;
        };
        if (from == null) {
            return false;
        }
        return jdbc.sql("""
                        update messaging.message set status = :to,
                          delivered_at = case when :to in ('DELIVERED', 'READ') then coalesce(delivered_at, :at)
                            else delivered_at end,
                          read_at = case when :to = 'READ' then :at else read_at end,
                          failed_at = case when :to = 'FAILED' then :at else failed_at end,
                          last_error = case when :to = 'FAILED' then :error else last_error end
                        where id = :id and status in (%s)""".formatted(from))
                .param("id", id)
                .param("to", to.name())
                .param("at", java.sql.Timestamp.from(at))
                .param("error", error)
                .update() == 1;
    }

    /**
     * Message accepté par le fournisseur : état, référence et correspondance pour les accusés ; sort de la file. Un
     * message {@code redact} (modèle sensible) perd son texte et ses paramètres.
     */
    public void sent(UUID id, String provider, String reference, int attempts, Instant at, boolean redact) {
        jdbc.sql("""
                        update messaging.message set status = 'SENT', provider = :provider, provider_ref = :reference,
                          attempts = :attempts, last_error = null, sent_at = :at
                        where id = :id""")
                .param("id", id)
                .param("provider", provider)
                .param("reference", reference)
                .param("attempts", attempts)
                .param("at", java.sql.Timestamp.from(at))
                .update();
        jdbc.sql("""
                        insert into messaging.provider_reference (provider, provider_ref, tenant_id, message_id)
                        values (:provider, :reference, :tenant, :id) on conflict do nothing""")
                .param("provider", provider)
                .param("reference", reference)
                .param("tenant", TenantContext.require())
                .param("id", id)
                .update();
        if (redact) {
            redact(id);
        }
        dequeue(id);
    }

    /** Échec reprenable : essais, dernière erreur, prochaine échéance ; le bail est rendu. */
    public void retry(UUID id, int attempts, Instant next, String error) {
        jdbc.sql("update messaging.message set attempts = :attempts, last_error = :error where id = :id")
                .param("id", id)
                .param("attempts", attempts)
                .param("error", error)
                .update();
        postpone(id, next);
    }

    /** Reporte le message à {@code next} sans compter d'essai. */
    public void postpone(UUID id, Instant next) {
        jdbc.sql("update messaging.message_queue set next_attempt_at = :next, leased_until = null where message_id = :id")
                .param("id", id)
                .param("next", java.sql.Timestamp.from(next))
                .update();
    }

    /** Échec définitif ({@code FAILED}) ou remplacement par un SMS ({@code FALLBACK}) ; sort de la file. */
    public void close(UUID id, MessageStatus status, int attempts, String error, Instant at, boolean redact) {
        jdbc.sql("""
                        update messaging.message set status = :status, attempts = :attempts, last_error = :error,
                          failed_at = :at
                        where id = :id""")
                .param("id", id)
                .param("status", status.name())
                .param("attempts", attempts)
                .param("error", error)
                .param("at", java.sql.Timestamp.from(at))
                .update();
        if (redact) {
            redact(id);
        }
        dequeue(id);
    }

    private void redact(UUID id) {
        jdbc.sql("update messaging.message set text = :redacted, params = '{}'::jsonb where id = :id")
                .param("id", id)
                .param("redacted", REDACTED)
                .update();
    }

    private void dequeue(UUID id) {
        jdbc.sql("delete from messaging.message_queue where message_id = :id").param("id", id).update();
    }

    private static Stored stored(ResultSet rs, int row) throws SQLException {
        Integer version = rs.getObject("template_version", Integer.class);
        NewMessage message = new NewMessage(MessageChannel.valueOf(rs.getString("channel")), rs.getString("recipient"),
                rs.getString("text"), rs.getString("purpose"), rs.getObject("subject_id", UUID.class),
                rs.getObject("party_id", UUID.class), rs.getString("template"), version, rs.getString("language"),
                JSON.readValue(rs.getString("params"), PARAMS));
        return new Stored(rs.getObject("id", UUID.class), rs.getObject("tenant_id", UUID.class), message,
                MessageStatus.valueOf(rs.getString("status")), rs.getInt("attempts"));
    }

    /** Messages d'un client, du plus récent au plus ancien (identifiants v7, croissants dans le temps). */
    public List<MessageHistory.Entry> history(UUID partyId, UUID before, int max) {
        return jdbc.sql("""
                        select id, channel, template, purpose, subject_id, status, recipient, text, created_at, sent_at,
                          delivered_at, read_at, failed_at, last_error, fallback_of
                        from messaging.message
                        where party_id = :party and (cast(:before as uuid) is null or id < cast(:before as uuid))
                        order by id desc
                        limit :max""")
                .param("party", partyId)
                .param("before", before)
                .param("max", max)
                .query((rs, n) -> new MessageHistory.Entry(rs.getObject("id", UUID.class),
                        MessageChannel.valueOf(rs.getString("channel")), rs.getString("template"),
                        rs.getString("purpose"), rs.getObject("subject_id", UUID.class),
                        MessageStatus.valueOf(rs.getString("status")), rs.getString("recipient"),
                        REDACTED.equals(rs.getString("text")) ? null : rs.getString("text"), at(rs, "created_at"),
                        at(rs, "sent_at"), at(rs, "delivered_at"), at(rs, "read_at"), at(rs, "failed_at"),
                        rs.getString("last_error"), rs.getObject("fallback_of", UUID.class)))
                .list();
    }

    private static Instant at(ResultSet rs, String column) throws SQLException {
        Timestamp value = rs.getTimestamp(column);
        return value == null ? null : value.toInstant();
    }
}
