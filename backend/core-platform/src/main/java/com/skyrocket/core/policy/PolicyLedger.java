package com.skyrocket.core.policy;

import com.skyrocket.core.common.tenancy.TenantContext;
import com.skyrocket.core.policy.PolicyTimeline.Segment;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/**
 * Journal des transactions et versions bi-temporelles des contrats du locataire courant (§5.6, ADR-0006). Les
 * transactions ne font que s'ajouter ; une version ne change que pour être close quand une transaction la remplace.
 */
@Repository
public class PolicyLedger {

    private static final String TRANSACTION = "id, policy_id, sequence, type, effective_on, recorded_at, recorded_by,"
            + " reason, note, refund, currency, ends_on, document_id, duplicate_of";

    private final JdbcClient jdbc;

    PolicyLedger(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** Versions courantes (telles que connues maintenant), par date d'effet. */
    public List<Segment> currentSegments(UUID policyId) {
        return jdbc.sql("select status, lower(valid) as starts, upper(valid) as ends from policy.version"
                        + " where policy_id = :policy and upper_inf(recorded) order by lower(valid)")
                .param("policy", policyId)
                .query(PolicyLedger::segment)
                .list();
    }

    /** Versions telles qu'elles étaient connues à l'instant {@code asOf} (lecture bi-temporelle). */
    public List<Segment> segmentsAsOf(UUID policyId, Instant asOf) {
        return jdbc.sql("select status, lower(valid) as starts, upper(valid) as ends from policy.version"
                        + " where policy_id = :policy and recorded @> cast(:asOf as timestamptz) order by lower(valid)")
                .param("policy", policyId)
                .param("asOf", Timestamp.from(asOf))
                .query(PolicyLedger::segment)
                .list();
    }

    /** Transactions du contrat, dans l'ordre. */
    public List<PolicyTransaction> transactions(UUID policyId) {
        return jdbc.sql("select " + TRANSACTION + " from policy.transaction where policy_id = :policy order by sequence")
                .param("policy", policyId)
                .query(PolicyLedger::transaction)
                .list();
    }

    /** Page de transactions du contrat, dans l'ordre, après le numéro {@code after} (exclu) s'il est donné. */
    public List<PolicyTransaction> transactions(UUID policyId, Integer after, int limit) {
        return jdbc.sql("select " + TRANSACTION + " from policy.transaction where policy_id = :policy"
                        + " and (cast(:after as integer) is null or sequence > cast(:after as integer))"
                        + " order by sequence limit :limit")
                .param("policy", policyId)
                .param("after", after)
                .param("limit", limit)
                .query(PolicyLedger::transaction)
                .list();
    }

    /** Numéro d'ordre de la prochaine transaction du contrat. */
    int nextSequence(UUID policyId) {
        return jdbc.sql("select coalesce(max(sequence), 0) + 1 from policy.transaction where policy_id = :policy")
                .param("policy", policyId)
                .query(Integer.class)
                .single();
    }

    /**
     * Enregistre la transaction (numérotée ici si son numéro est nul) et la frise qu'elle laisse : chaque version
     * courante absente de {@code next} est close à l'instant d'enregistrement, chaque période nouvelle est ajoutée.
     * Rend la transaction enregistrée.
     */
    public PolicyTransaction record(Policy policy, PolicyTransaction transaction, List<Segment> next) {
        int sequence = transaction.sequence() > 0 ? transaction.sequence() : nextSequence(policy.id());
        Instant at = transaction.recordedAt();
        UUID id = jdbc.sql("""
                        insert into policy.transaction (tenant_id, policy_id, sequence, type, effective_on, recorded_at,
                          recorded_by, reason, note, refund, currency, ends_on, document_id, duplicate_of)
                        values (:tenant, :policy, :sequence, :type, :effectiveOn, :recordedAt, :recordedBy, :reason,
                          :note, :refund, :currency, :endsOn, :document, :duplicateOf)
                        returning id
                        """)
                .param("tenant", TenantContext.require())
                .param("policy", policy.id())
                .param("sequence", sequence)
                .param("type", transaction.type().name())
                .param("effectiveOn", transaction.effectiveOn())
                .param("recordedAt", Timestamp.from(at))
                .param("recordedBy", transaction.recordedBy())
                .param("reason", transaction.reason())
                .param("note", transaction.note())
                .param("refund", transaction.refund())
                .param("currency", transaction.currency())
                .param("endsOn", transaction.endsOn())
                .param("document", transaction.documentId())
                .param("duplicateOf", transaction.duplicateOf() == null ? null : transaction.duplicateOf().name())
                .query(UUID.class)
                .single();
        List<Segment> kept = new ArrayList<>();
        for (CurrentVersion current : currentVersions(policy.id())) {
            if (next.contains(current.segment())) {
                kept.add(current.segment());
            } else {
                jdbc.sql("update policy.version set recorded = tstzrange(lower(recorded), :at) where id = :id")
                        .param("at", Timestamp.from(at))
                        .param("id", current.id())
                        .update();
            }
        }
        for (Segment segment : next) {
            if (!kept.contains(segment)) {
                jdbc.sql("""
                                insert into policy.version (tenant_id, policy_id, transaction_id, status, valid, recorded)
                                values (:tenant, :policy, :transaction, :status, daterange(:from, :to),
                                  tstzrange(:at, null))
                                """)
                        .param("tenant", TenantContext.require())
                        .param("policy", policy.id())
                        .param("transaction", id)
                        .param("status", segment.status().name())
                        .param("from", segment.from())
                        .param("to", segment.toExclusive())
                        .param("at", Timestamp.from(at))
                        .update();
            }
        }
        return new PolicyTransaction(id, policy.id(), sequence, transaction.type(), transaction.effectiveOn(), at,
                transaction.recordedBy(), transaction.reason(), transaction.note(), transaction.refund(),
                transaction.currency(), transaction.endsOn(), transaction.documentId(), transaction.duplicateOf());
    }

    private record CurrentVersion(UUID id, Segment segment) {}

    private List<CurrentVersion> currentVersions(UUID policyId) {
        return jdbc.sql("select id, status, lower(valid) as starts, upper(valid) as ends from policy.version"
                        + " where policy_id = :policy and upper_inf(recorded) order by lower(valid)")
                .param("policy", policyId)
                .query((rs, row) -> new CurrentVersion(rs.getObject("id", UUID.class), segment(rs, row)))
                .list();
    }

    private static Segment segment(ResultSet rs, int row) throws SQLException {
        return new Segment(PolicyStatus.valueOf(rs.getString("status")), rs.getObject("starts", LocalDate.class),
                rs.getObject("ends", LocalDate.class));
    }

    private static PolicyTransaction transaction(ResultSet rs, int row) throws SQLException {
        return new PolicyTransaction(
                rs.getObject("id", UUID.class),
                rs.getObject("policy_id", UUID.class),
                rs.getInt("sequence"),
                PolicyTransactionType.valueOf(rs.getString("type")),
                rs.getObject("effective_on", LocalDate.class),
                rs.getTimestamp("recorded_at").toInstant(),
                rs.getString("recorded_by"),
                rs.getString("reason"),
                rs.getString("note"),
                rs.getBigDecimal("refund"),
                rs.getString("currency"),
                rs.getObject("ends_on", LocalDate.class),
                rs.getObject("document_id", UUID.class),
                rs.getString("duplicate_of") == null ? null : DuplicateDocument.valueOf(rs.getString("duplicate_of")));
    }
}
