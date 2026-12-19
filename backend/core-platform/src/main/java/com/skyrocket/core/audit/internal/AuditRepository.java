package com.skyrocket.core.audit.internal;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** Accès aux tables {@code audit.entry} et {@code audit.chain_head} (sous RLS). */
@Repository
public class AuditRepository {

    private static final String COLUMNS = """
            sequence, occurred_at, action, object_type, object_id, object_label, actor_subject, actor_name,
            details::text as details, previous_hash, hash
            """;

    /** Tête de chaîne d'un locataire : dernière séquence et dernière empreinte. */
    public record Head(long sequence, String hash) {}

    /** Entrée telle que stockée ; {@code details} est le JSON restitué par PostgreSQL. */
    public record StoredEntry(
            long sequence,
            Instant occurredAt,
            String action,
            String objectType,
            UUID objectId,
            String objectLabel,
            String actorSubject,
            String actorName,
            String details,
            String previousHash,
            String hash) {}

    private final JdbcClient jdbc;

    public AuditRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** Verrouille la tête de chaîne du locataire jusqu'à la fin de la transaction ; la crée au premier ajout. */
    public Head lockHead(UUID tenant) {
        jdbc.sql("insert into audit.chain_head (tenant_id, sequence, hash) values (:tenant, 0, :genesis)"
                        + " on conflict do nothing")
                .param("tenant", tenant)
                .param("genesis", AuditHashes.GENESIS)
                .update();
        return jdbc.sql("select sequence, hash from audit.chain_head where tenant_id = :tenant for update")
                .param("tenant", tenant)
                .query((row, n) -> new Head(row.getLong("sequence"), row.getString("hash")))
                .single();
    }

    public Optional<Head> head(UUID tenant) {
        return jdbc.sql("select sequence, hash from audit.chain_head where tenant_id = :tenant")
                .param("tenant", tenant)
                .query((row, n) -> new Head(row.getLong("sequence"), row.getString("hash")))
                .optional();
    }

    /** Forme normalisée par PostgreSQL d'un document JSON : celle qui sera stockée et relue. */
    public String normalizeJson(String json) {
        return jdbc.sql("select cast(:json as jsonb)::text").param("json", json).query(String.class).single();
    }

    public void append(UUID tenant, StoredEntry entry) {
        jdbc.sql(
                        """
                        insert into audit.entry (tenant_id, sequence, occurred_at, action, object_type, object_id,
                          object_label, actor_subject, actor_name, details, previous_hash, hash)
                        values (:tenant, :sequence, :occurredAt, :action, :objectType, :objectId,
                          :objectLabel, :actorSubject, :actorName, cast(:details as jsonb), :previousHash, :hash)
                        """)
                .param("tenant", tenant)
                .param("sequence", entry.sequence())
                .param("occurredAt", OffsetDateTime.ofInstant(entry.occurredAt(), ZoneOffset.UTC))
                .param("action", entry.action())
                .param("objectType", entry.objectType())
                .param("objectId", entry.objectId())
                .param("objectLabel", entry.objectLabel())
                .param("actorSubject", entry.actorSubject())
                .param("actorName", entry.actorName())
                .param("details", entry.details())
                .param("previousHash", entry.previousHash())
                .param("hash", entry.hash())
                .update();
    }

    public void moveHead(UUID tenant, long sequence, String hash) {
        jdbc.sql("update audit.chain_head set sequence = :sequence, hash = :hash where tenant_id = :tenant")
                .param("sequence", sequence)
                .param("hash", hash)
                .param("tenant", tenant)
                .update();
    }

    /** Entrées d'un objet après la séquence {@code after}, dans l'ordre, {@code limit} au plus. */
    public List<StoredEntry> entriesFor(String objectType, UUID objectId, long after, int limit) {
        return jdbc.sql("select " + COLUMNS + " from audit.entry"
                        + " where object_type = :objectType and object_id = :objectId and sequence > :after"
                        + " order by sequence limit :limit")
                .param("objectType", objectType)
                .param("objectId", objectId)
                .param("after", after)
                .param("limit", limit)
                .query(AuditRepository::map)
                .list();
    }

    /** Toutes les entrées du locataire après la séquence {@code after}, dans l'ordre, {@code limit} au plus. */
    public List<StoredEntry> entriesAfter(long after, int limit) {
        return jdbc.sql("select " + COLUMNS + " from audit.entry where sequence > :after order by sequence limit :limit")
                .param("after", after)
                .param("limit", limit)
                .query(AuditRepository::map)
                .list();
    }

    private static StoredEntry map(ResultSet row, int n) throws SQLException {
        return new StoredEntry(
                row.getLong("sequence"),
                row.getObject("occurred_at", OffsetDateTime.class).toInstant(),
                row.getString("action"),
                row.getString("object_type"),
                row.getObject("object_id", UUID.class),
                row.getString("object_label"),
                row.getString("actor_subject"),
                row.getString("actor_name"),
                row.getString("details"),
                row.getString("previous_hash"),
                row.getString("hash"));
    }
}
