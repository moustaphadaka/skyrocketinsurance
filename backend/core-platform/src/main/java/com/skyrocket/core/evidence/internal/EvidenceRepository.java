package com.skyrocket.core.evidence.internal;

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

/** Accès à la table {@code evidence.step} (sous RLS, en ajout seul). */
@Repository
public class EvidenceRepository {

    private static final String COLUMNS = """
            tenant_id, subject_type, subject_id, sequence, occurred_at, step, subject_label, actor_subject, actor_name,
            ip, user_agent, documents::text as documents, details::text as details, previous_hash, hash, seal,
            seal_key_id
            """;

    /** Étape telle que stockée ; {@code documents} et {@code details} sont le JSON restitué par PostgreSQL. */
    public record StoredStep(
            UUID tenantId,
            String subjectType,
            UUID subjectId,
            int sequence,
            Instant occurredAt,
            String step,
            String subjectLabel,
            String actorSubject,
            String actorName,
            String ip,
            String userAgent,
            String documents,
            String details,
            String previousHash,
            String hash,
            String seal,
            String sealKeyId) {}

    /** Dernière étape d'un dossier : rang et empreinte. */
    public record Last(int sequence, String hash) {}

    private final JdbcClient jdbc;

    public EvidenceRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** Forme normalisée par PostgreSQL d'un document JSON : celle qui sera stockée et relue. */
    public String normalizeJson(String json) {
        return jdbc.sql("select cast(:json as jsonb)::text").param("json", json).query(String.class).single();
    }

    public Optional<Last> last(String subjectType, UUID subjectId) {
        return jdbc.sql("select sequence, hash from evidence.step where subject_type = :type and subject_id = :id"
                        + " order by sequence desc limit 1")
                .param("type", subjectType)
                .param("id", subjectId)
                .query((row, n) -> new Last(row.getInt("sequence"), row.getString("hash")))
                .optional();
    }

    public void append(StoredStep step) {
        jdbc.sql("""
                        insert into evidence.step (tenant_id, subject_type, subject_id, sequence, occurred_at, step,
                          subject_label, actor_subject, actor_name, ip, user_agent, documents, details, previous_hash,
                          hash, seal, seal_key_id)
                        values (:tenant, :type, :id, :sequence, :occurredAt, :step, :label, :actorSubject, :actorName,
                          :ip, :userAgent, cast(:documents as jsonb), cast(:details as jsonb), :previousHash, :hash,
                          :seal, :sealKeyId)
                        """)
                .param("tenant", step.tenantId())
                .param("type", step.subjectType())
                .param("id", step.subjectId())
                .param("sequence", step.sequence())
                .param("occurredAt", OffsetDateTime.ofInstant(step.occurredAt(), ZoneOffset.UTC))
                .param("step", step.step())
                .param("label", step.subjectLabel())
                .param("actorSubject", step.actorSubject())
                .param("actorName", step.actorName())
                .param("ip", step.ip())
                .param("userAgent", step.userAgent())
                .param("documents", step.documents())
                .param("details", step.details())
                .param("previousHash", step.previousHash())
                .param("hash", step.hash())
                .param("seal", step.seal())
                .param("sealKeyId", step.sealKeyId())
                .update();
    }

    /** Étapes d'un dossier, dans l'ordre. */
    public List<StoredStep> steps(String subjectType, UUID subjectId) {
        return jdbc.sql("select " + COLUMNS + " from evidence.step where subject_type = :type and subject_id = :id"
                        + " order by sequence")
                .param("type", subjectType)
                .param("id", subjectId)
                .query(EvidenceRepository::map)
                .list();
    }

    private static StoredStep map(ResultSet row, int n) throws SQLException {
        return new StoredStep(
                row.getObject("tenant_id", UUID.class),
                row.getString("subject_type"),
                row.getObject("subject_id", UUID.class),
                row.getInt("sequence"),
                row.getObject("occurred_at", OffsetDateTime.class).toInstant(),
                row.getString("step"),
                row.getString("subject_label"),
                row.getString("actor_subject"),
                row.getString("actor_name"),
                row.getString("ip"),
                row.getString("user_agent"),
                row.getString("documents"),
                row.getString("details"),
                row.getString("previous_hash"),
                row.getString("hash"),
                row.getString("seal"),
                row.getString("seal_key_id"));
    }
}
