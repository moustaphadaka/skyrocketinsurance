package com.skyrocket.core.docai;

import com.skyrocket.core.common.tenancy.TenantContext;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import tools.jackson.databind.json.JsonMapper;

/**
 * Pièces du locataire courant ({@code docai.piece}, sous isolation) et file de lecture ({@code docai.piece_queue}, hors
 * isolation : le worker la parcourt pour tous les locataires).
 */
@Repository
class PieceRepository {

    static final JsonMapper JSON = JsonMapper.builder().build();

    private static final String COLUMNS = "id, quote_number, quote_id, document_type, document_id, file_name,"
            + " media_type, size_bytes, sha256, status, policy_code, policy_version, uploaded_at, uploaded_by,"
            + " decided_at, decided_by, decision, version, audit_status, audit";

    private final JdbcClient jdbc;

    PieceRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** Sérialise les dépôts d'un même dossier jusqu'à la fin de la transaction. */
    void lockDossier(String quoteNumber) {
        jdbc.sql("select pg_advisory_xact_lock(hashtextextended(:key, 0))")
                .param("key", "docai.piece:" + TenantContext.require() + ":" + quoteNumber)
                .query((rs, row) -> 1)
                .single();
    }

    Piece insert(Piece piece) {
        UUID id = jdbc.sql("""
                        insert into docai.piece (tenant_id, quote_number, quote_id, document_type, document_id,
                          file_name, media_type, size_bytes, sha256, status, policy_code, policy_version, uploaded_at,
                          uploaded_by)
                        values (:tenant, :quoteNumber, :quoteId, :type, :documentId, :fileName, :mediaType, :size,
                          :sha256, :status, :policyCode, :policyVersion, :uploadedAt, :uploadedBy)
                        returning id
                        """)
                .param("tenant", TenantContext.require())
                .param("quoteNumber", piece.quoteNumber())
                .param("quoteId", piece.quoteId())
                .param("type", piece.type().name())
                .param("documentId", piece.documentId())
                .param("fileName", piece.fileName())
                .param("mediaType", piece.mediaType())
                .param("size", piece.size())
                .param("sha256", piece.sha256())
                .param("status", piece.status().name())
                .param("policyCode", piece.policyCode())
                .param("policyVersion", piece.policyVersion())
                .param("uploadedAt", Timestamp.from(piece.uploadedAt()))
                .param("uploadedBy", piece.uploadedBy())
                .query(UUID.class)
                .single();
        return find(id).orElseThrow();
    }

    /** Remplace les pièces du type dans le dossier et les retire de la file ; identifiants des pièces remplacées. */
    List<UUID> supersede(String quoteNumber, DocumentType type) {
        List<UUID> superseded = jdbc.sql("update docai.piece set status = 'SUPERSEDED', version = version + 1"
                        + " where quote_number = :number and document_type = :type and status <> 'SUPERSEDED'"
                        + " returning id")
                .param("number", quoteNumber)
                .param("type", type.name())
                .query(UUID.class)
                .list();
        if (!superseded.isEmpty()) {
            jdbc.sql("delete from docai.piece_queue where piece_id in (:ids)").param("ids", superseded).update();
        }
        return superseded;
    }

    void enqueue(UUID pieceId, Instant at) {
        jdbc.sql("insert into docai.piece_queue (piece_id, tenant_id, next_attempt_at) values (:id, :tenant, :at)")
                .param("id", pieceId)
                .param("tenant", TenantContext.require())
                .param("at", Timestamp.from(at))
                .update();
    }

    /** Corrections d'un agent, une ligne par champ changé, pour le jeu d'évaluation (§7.8). */
    void recordCorrections(Piece piece, PieceDecision previous, List<PieceDecision.Correction> corrections,
            String by, Instant at) {
        for (PieceDecision.Correction correction : corrections) {
            jdbc.sql("""
                            insert into docai.correction (tenant_id, piece_id, document_type, field, model_value,
                                corrected_value, model, schema_version, corrected_by, corrected_at)
                            values (:tenant, :piece, :type, :field, :before, :after, :model, :schema, :by, :at)""")
                    .param("tenant", TenantContext.require())
                    .param("piece", piece.id())
                    .param("type", piece.type().name())
                    .param("field", correction.field())
                    .param("before", correction.before())
                    .param("after", correction.after())
                    .param("model", previous == null ? null : previous.model())
                    .param("schema", previous == null ? null : previous.schemaVersion())
                    .param("by", by)
                    .param("at", Timestamp.from(at))
                    .update();
        }
    }

    /** Validation automatique tirée pour l'audit (§7.8), dans la transaction de la décision. */
    void markSampled(UUID id) {
        jdbc.sql("update docai.piece set audit_status = 'SAMPLED', audit = cast(:audit as jsonb) where id = :id")
                .param("audit", JSON.writeValueAsString(PieceAudit.sampled()))
                .param("id", id)
                .update();
    }

    /**
     * Audit d'un agent : état de l'audit, état et décision de la pièce (inchangés pour une confirmation), sous la
     * version attendue. Faux si la pièce a changé entre-temps.
     */
    boolean recordAudit(Piece piece, PieceAudit audit, PieceStatus status, PieceDecision decision, Instant decidedAt,
            String decidedBy) {
        return jdbc.sql("""
                        update docai.piece set audit_status = :auditStatus, audit = cast(:audit as jsonb),
                            status = :status, decision = cast(:decision as jsonb), decided_at = :decidedAt,
                            decided_by = :decidedBy, version = version + 1
                        where id = :id and version = :version""")
                .param("auditStatus", audit.status().name())
                .param("audit", JSON.writeValueAsString(audit))
                .param("status", status.name())
                .param("decision", JSON.writeValueAsString(decision))
                .param("decidedAt", Timestamp.from(decidedAt))
                .param("decidedBy", decidedBy)
                .param("id", piece.id())
                .param("version", piece.version())
                .update() == 1;
    }

    /** Validations tirées pour l'audit et pas encore auditées, les plus anciennes d'abord ({@code max} au plus). */
    List<Piece> sampled(int max) {
        return jdbc.sql("select " + COLUMNS + " from docai.piece where audit_status = 'SAMPLED' and status = 'VALIDATED'"
                        + " order by decided_at, id limit :max")
                .param("max", max)
                .query(PieceRepository::piece)
                .list();
    }

    Optional<Piece> find(UUID id) {
        return jdbc.sql("select " + COLUMNS + " from docai.piece where id = :id")
                .param("id", id)
                .query(PieceRepository::piece)
                .optional();
    }

    /** Pièces du locataire courant dans un statut, les plus anciennement décidées d'abord ({@code max} au plus). */
    List<Piece> inStatus(PieceStatus status, int max) {
        return jdbc.sql("select " + COLUMNS + " from docai.piece where status = :status order by decided_at, id"
                        + " limit :max")
                .param("status", status.name())
                .param("max", max)
                .query(PieceRepository::piece)
                .list();
    }

    /** Pièces du dossier, les plus récentes d'abord. */
    List<Piece> forDossier(String quoteNumber) {
        return jdbc.sql("select " + COLUMNS + " from docai.piece where quote_number = :number order by id desc")
                .param("number", quoteNumber)
                .query(PieceRepository::piece)
                .list();
    }

    /** Pièce de la file dont l'heure est venue, avec son locataire et ses essais déjà faits. */
    record Due(UUID pieceId, UUID tenantId, int attempts) {}

    /**
     * Réserve jusqu'à {@code limit} pièces dont l'heure est venue, tous locataires confondus : leur prochain essai est
     * repoussé à {@code lease}, le temps de les traiter ; une pièce abandonnée par un worker arrêté revient ensuite.
     */
    List<Due> claimDue(Instant now, Instant lease, int limit) {
        return jdbc.sql("""
                        update docai.piece_queue set next_attempt_at = :lease
                        where piece_id in (select piece_id from docai.piece_queue where next_attempt_at <= :now
                                           order by next_attempt_at limit :limit for update skip locked)
                        returning piece_id, tenant_id, attempts
                        """)
                .param("lease", Timestamp.from(lease))
                .param("now", Timestamp.from(now))
                .param("limit", limit)
                .query((rs, row) -> new Due(rs.getObject("piece_id", UUID.class), rs.getObject("tenant_id", UUID.class),
                        rs.getInt("attempts")))
                .list();
    }

    void reschedule(UUID pieceId, int attempts, Instant next) {
        jdbc.sql("update docai.piece_queue set attempts = :attempts, next_attempt_at = :next where piece_id = :id")
                .param("attempts", attempts)
                .param("next", Timestamp.from(next))
                .param("id", pieceId)
                .update();
    }

    void dequeue(UUID pieceId) {
        jdbc.sql("delete from docai.piece_queue where piece_id = :id").param("id", pieceId).update();
    }

    Optional<Piece> findForUpdate(UUID id) {
        return jdbc.sql("select " + COLUMNS + " from docai.piece where id = :id for update")
                .param("id", id)
                .query(PieceRepository::piece)
                .optional();
    }

    /**
     * Enregistre la décision sur la pièce de version {@code version} encore dans l'état {@code from} ; faux si elle a
     * changé entre-temps.
     */
    boolean decide(UUID id, long version, PieceStatus from, PieceStatus status, PieceDecision decision, Instant at,
            String by, String policyCode, String policyVersion) {
        return jdbc.sql("""
                        update docai.piece set status = :status, decision = cast(:decision as jsonb), decided_at = :at,
                          decided_by = :by, policy_code = :policyCode, policy_version = :policyVersion,
                          version = version + 1
                        where id = :id and version = :version and status = :from
                        """)
                .param("status", status.name())
                .param("decision", JSON.writeValueAsString(decision))
                .param("at", Timestamp.from(at))
                .param("by", by)
                .param("policyCode", policyCode)
                .param("policyVersion", policyVersion)
                .param("id", id)
                .param("version", version)
                .param("from", from.name())
                .update() == 1;
    }

    private static Piece piece(ResultSet rs, int row) throws SQLException {
        Timestamp decidedAt = rs.getTimestamp("decided_at");
        String decision = rs.getString("decision");
        return new Piece(rs.getObject("id", UUID.class), rs.getString("quote_number"),
                rs.getObject("quote_id", UUID.class), DocumentType.valueOf(rs.getString("document_type")),
                rs.getObject("document_id", UUID.class), rs.getString("file_name"), rs.getString("media_type"),
                rs.getLong("size_bytes"), rs.getString("sha256"), PieceStatus.valueOf(rs.getString("status")),
                rs.getString("policy_code"), rs.getString("policy_version"), rs.getTimestamp("uploaded_at").toInstant(),
                rs.getString("uploaded_by"), decidedAt == null ? null : decidedAt.toInstant(),
                rs.getString("decided_by"), decision == null ? null : JSON.readValue(decision, PieceDecision.class),
                rs.getLong("version"), audit(rs.getString("audit_status"), rs.getString("audit")));
    }

    private static PieceAudit audit(String status, String json) {
        if (status == null) {
            return null;
        }
        PieceAudit read = json == null ? PieceAudit.sampled() : JSON.readValue(json, PieceAudit.class);
        return new PieceAudit(PieceAudit.Status.valueOf(status), read.reason(), read.auditedBy(), read.auditedAt(),
                read.afterIssue());
    }
}
