package com.skyrocket.core.messaging.internal;

import com.skyrocket.core.common.tenancy.TenantContext;
import com.skyrocket.core.messaging.MessageChannel;
import com.skyrocket.core.messaging.MessageStatus;
import com.skyrocket.core.messaging.OutboundMessage;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;

/** Messages sortants (sous RLS) et file d'envoi (hors RLS) ; les instants sont fournis par l'appelant. */
public class MessageRepository {

    /** Message en file, tel que le répartiteur le lit. */
    public record Stored(UUID id, UUID tenantId, MessageChannel channel, String recipient, String text, String purpose,
            UUID subjectId, UUID partyId, MessageStatus status, int attempts) {}

    /** Message dû de la file : identifiant et locataire. */
    public record Due(UUID messageId, UUID tenantId) {}

    private static final String COLUMNS = "id, tenant_id, channel, recipient, text, purpose, subject_id, party_id, "
            + "status, attempts";

    private final JdbcClient jdbc;

    public MessageRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** Enregistre le message en file et l'enfile, dû à {@code now} ; rend son identifiant. */
    public UUID insert(OutboundMessage message, UUID fallbackOf, Instant now) {
        UUID tenant = TenantContext.require();
        UUID id = jdbc.sql("""
                        insert into messaging.message (tenant_id, channel, recipient, text, purpose, subject_id,
                          status, fallback_of, created_at)
                        values (:tenant, :channel, :recipient, :text, :purpose, :subject, 'QUEUED', :fallbackOf, :now)
                        returning id""")
                .param("tenant", tenant)
                .param("channel", message.channel().name())
                .param("recipient", message.recipient())
                .param("text", message.text())
                .param("purpose", message.purpose())
                .param("subject", message.subjectId())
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

    /** Message accepté par le fournisseur : état, référence et correspondance pour les accusés ; sort de la file. */
    public void sent(UUID id, String provider, String reference, int attempts, Instant at) {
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
    public void close(UUID id, MessageStatus status, int attempts, String error, Instant at) {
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
        dequeue(id);
    }

    private void dequeue(UUID id) {
        jdbc.sql("delete from messaging.message_queue where message_id = :id").param("id", id).update();
    }

    private static Stored stored(ResultSet rs, int row) throws SQLException {
        return new Stored(rs.getObject("id", UUID.class), rs.getObject("tenant_id", UUID.class),
                MessageChannel.valueOf(rs.getString("channel")), rs.getString("recipient"), rs.getString("text"),
                rs.getString("purpose"), rs.getObject("subject_id", UUID.class), rs.getObject("party_id", UUID.class),
                MessageStatus.valueOf(rs.getString("status")), rs.getInt("attempts"));
    }
}
