package com.skyrocket.core.policy;

import com.skyrocket.core.common.tenancy.TenantContext;
import com.skyrocket.core.policy.PolicyTimeline.Segment;
import com.skyrocket.core.product.SalePrice;
import java.math.BigDecimal;
import java.sql.Array;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * Journal des transactions et versions bi-temporelles des contrats du locataire courant (§5.6, ADR-0006). Les
 * transactions ne font que s'ajouter ; une version ne change que pour être close quand une transaction la remplace.
 */
@Repository
public class PolicyLedger {

    private static final String TRANSACTION = "id, policy_id, sequence, type, effective_on, recorded_at, recorded_by,"
            + " reason, note, refund, currency, ends_on, document_id, duplicate_of";

    private static final String ENDORSEMENT = "transaction_id, sequence, reason, changes::text as changes,"
            + " plan_before, plan_after, options_before, options_after, price_before::text as price_before,"
            + " price_after::text as price_after, net_change, taxes_change, rounding_change, total_change, invoice_id";

    private final JdbcClient jdbc;
    private final ObjectMapper json;

    PolicyLedger(JdbcClient jdbc, ObjectMapper json) {
        this.jdbc = jdbc;
        this.json = json;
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

    /** Avenant de la transaction {@code endorsement.transactionId()}, enregistrée par {@link #record}. */
    public void recordEndorsement(Policy policy, PolicyEndorsement endorsement) {
        ArrayNode changes = json.createArrayNode();
        for (EndorsementChanges.Change change : endorsement.changes()) {
            ObjectNode node = changes.addObject().put("question", change.question());
            node.set("before", change.before());
            node.set("after", change.after());
        }
        EndorsementPremium.Lines premium = endorsement.premium();
        jdbc.sql("""
                        insert into policy.endorsement (transaction_id, tenant_id, policy_id, sequence, reason, changes,
                          plan_before, plan_after, options_before, options_after, price_before, price_after,
                          net_change, taxes_change, rounding_change, total_change, invoice_id)
                        values (:transaction, :tenant, :policy, :sequence, :reason, cast(:changes as jsonb),
                          :planBefore, :planAfter, :optionsBefore, :optionsAfter, cast(:priceBefore as jsonb),
                          cast(:priceAfter as jsonb), :net, :taxes, :rounding, :total, :invoice)
                        """)
                .param("transaction", endorsement.transactionId())
                .param("tenant", TenantContext.require())
                .param("policy", policy.id())
                .param("sequence", endorsement.sequence())
                .param("reason", endorsement.reason().name())
                .param("changes", json.writeValueAsString(changes))
                .param("planBefore", endorsement.planBefore())
                .param("planAfter", endorsement.planAfter())
                .param("optionsBefore", endorsement.optionsBefore().toArray(String[]::new))
                .param("optionsAfter", endorsement.optionsAfter().toArray(String[]::new))
                .param("priceBefore", json.writeValueAsString(endorsement.priceBefore()))
                .param("priceAfter", json.writeValueAsString(endorsement.priceAfter()))
                .param("net", premium.netPremium())
                .param("taxes", premium.taxes())
                .param("rounding", premium.rounding())
                .param("total", premium.total())
                .param("invoice", endorsement.invoiceId())
                .update();
    }

    /** Avenant d'une transaction, vide si elle n'est pas un avenant (ou d'un autre locataire). */
    public Optional<PolicyEndorsement> endorsement(UUID transactionId) {
        return jdbc.sql("select " + ENDORSEMENT + " from policy.endorsement where transaction_id = :id")
                .param("id", transactionId)
                .query(this::mapEndorsement)
                .optional();
    }

    /** Avenants du contrat, dans l'ordre de leurs transactions. */
    public List<PolicyEndorsement> endorsements(UUID policyId) {
        return jdbc.sql("select " + ENDORSEMENT + " from policy.endorsement where policy_id = :id order by sequence")
                .param("id", policyId)
                .query(this::mapEndorsement)
                .list();
    }

    private PolicyEndorsement mapEndorsement(ResultSet rs, int row) throws SQLException {
        List<EndorsementChanges.Change> changes = new ArrayList<>();
        for (JsonNode change : json.readTree(rs.getString("changes"))) {
            changes.add(new EndorsementChanges.Change(change.get("question").asString(), answer(change.get("before")),
                    answer(change.get("after"))));
        }
        return new PolicyEndorsement(
                rs.getObject("transaction_id", UUID.class),
                rs.getInt("sequence"),
                EndorsementReason.valueOf(rs.getString("reason")),
                changes,
                rs.getString("plan_before"),
                rs.getString("plan_after"),
                strings(rs.getArray("options_before")),
                strings(rs.getArray("options_after")),
                json.readValue(rs.getString("price_before"), SalePrice.class),
                json.readValue(rs.getString("price_after"), SalePrice.class),
                new EndorsementPremium.Lines(amount(rs.getBigDecimal("net_change")),
                        amount(rs.getBigDecimal("taxes_change")), amount(rs.getBigDecimal("rounding_change")),
                        amount(rs.getBigDecimal("total_change"))),
                rs.getObject("invoice_id", UUID.class));
    }

    private static JsonNode answer(JsonNode node) {
        return node == null || node.isNull() ? null : node;
    }

    /** Montant lu sans les zéros de l'échelle de la colonne : 49500.00 se relit 49500. */
    private static BigDecimal amount(BigDecimal value) {
        BigDecimal plain = value.stripTrailingZeros();
        return plain.scale() < 0 ? plain.setScale(0) : plain;
    }

    private static List<String> strings(Array array) throws SQLException {
        return array == null ? List.of() : Arrays.asList((String[]) array.getArray());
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
