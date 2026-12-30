package com.skyrocket.core.policy;

import com.skyrocket.core.common.tenancy.TenantContext;
import com.skyrocket.core.policy.EndorsementChanges.Change;
import com.skyrocket.core.product.SalePrice;
import java.sql.Array;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * Propositions de renouvellement des contrats du locataire courant (§5.7) : ajoutées à la préparation, elles ne
 * changent ensuite que par leur décision.
 */
@Repository
class RenewalRepository {

    private static final String COLUMNS = "id, policy_id, term, state, mode, starts_on, ends_on, version_number, plan,"
            + " options, inputs::text as inputs, answers::text as answers, changes::text as changes,"
            + " price::text as price, note, prepared_at, prepared_by, decided_at, decided_by, transaction_id";
    private static final TypeReference<Map<String, JsonNode>> VALUES = new TypeReference<>() {};

    private final JdbcClient jdbc;
    private final ObjectMapper json;

    RenewalRepository(JdbcClient jdbc, ObjectMapper json) {
        this.jdbc = jdbc;
        this.json = json;
    }

    /**
     * Enregistre la proposition et la relit.
     *
     * @throws org.springframework.dao.DataIntegrityViolationException si le contrat a déjà une proposition ouverte, ou
     *     une proposition acceptée pour ce terme
     */
    PolicyRenewal insert(PolicyRenewal renewal) {
        ArrayNode changes = json.createArrayNode();
        for (Change change : renewal.changes()) {
            ObjectNode node = changes.addObject().put("question", change.question());
            node.set("before", change.before());
            node.set("after", change.after());
        }
        UUID id = jdbc.sql("""
                        insert into policy.renewal (tenant_id, policy_id, term, state, mode, starts_on, ends_on,
                          version_number, plan, options, inputs, answers, changes, price, total, currency, note,
                          prepared_at, prepared_by, decided_at, decided_by, transaction_id)
                        values (:tenant, :policy, :term, :state, :mode, :startsOn, :endsOn, :versionNumber, :plan,
                          :options, cast(:inputs as jsonb), cast(:answers as jsonb), cast(:changes as jsonb),
                          cast(:price as jsonb), :total, :currency, :note, :preparedAt, :preparedBy, :decidedAt,
                          :decidedBy, :transaction)
                        returning id
                        """)
                .param("tenant", TenantContext.require())
                .param("policy", renewal.policyId())
                .param("term", renewal.term())
                .param("state", renewal.state().name())
                .param("mode", renewal.mode().name())
                .param("startsOn", renewal.startsOn())
                .param("endsOn", renewal.endsOn())
                .param("versionNumber", renewal.versionNumber())
                .param("plan", renewal.plan())
                .param("options", renewal.options().toArray(String[]::new))
                .param("inputs", json.writeValueAsString(renewal.inputs()))
                .param("answers", json.writeValueAsString(renewal.answers()))
                .param("changes", json.writeValueAsString(changes))
                .param("price", json.writeValueAsString(renewal.price()))
                .param("total", renewal.total())
                .param("currency", renewal.currency())
                .param("note", renewal.note())
                .param("preparedAt", Timestamp.from(renewal.preparedAt()))
                .param("preparedBy", renewal.preparedBy())
                .param("decidedAt", renewal.decidedAt() == null ? null : Timestamp.from(renewal.decidedAt()))
                .param("decidedBy", renewal.decidedBy())
                .param("transaction", renewal.transactionId())
                .query(UUID.class)
                .single();
        return find(id).orElseThrow();
    }

    Optional<PolicyRenewal> find(UUID id) {
        return jdbc.sql("select " + COLUMNS + " from policy.renewal where id = :id")
                .param("id", id)
                .query(this::map)
                .optional();
    }

    /** Proposition ouverte du contrat. */
    Optional<PolicyRenewal> open(UUID policyId) {
        return jdbc.sql("select " + COLUMNS + " from policy.renewal where policy_id = :policy and state = 'PROPOSED'")
                .param("policy", policyId)
                .query(this::map)
                .optional();
    }

    /** Dernière proposition préparée pour le contrat, quel que soit son état. */
    Optional<PolicyRenewal> latest(UUID policyId) {
        return jdbc.sql("select " + COLUMNS + " from policy.renewal where policy_id = :policy"
                        + " order by prepared_at desc, id desc limit 1")
                .param("policy", policyId)
                .query(this::map)
                .optional();
    }

    /** Proposition acceptée du contrat pour le terme donné. */
    Optional<PolicyRenewal> accepted(UUID policyId, int term) {
        return jdbc.sql("select " + COLUMNS + " from policy.renewal where policy_id = :policy and term = :term"
                        + " and state = 'ACCEPTED'")
                .param("policy", policyId)
                .param("term", term)
                .query(this::map)
                .optional();
    }

    /** Propositions ouvertes dont la période commence au plus tard le {@code day} : l'échéance du contrat est passée. */
    List<PolicyRenewal> openStartingBy(LocalDate day) {
        return jdbc.sql("select " + COLUMNS + " from policy.renewal where state = 'PROPOSED' and starts_on <= :day"
                        + " order by starts_on, id")
                .param("day", day)
                .query(this::map)
                .list();
    }

    /**
     * Décision de la proposition {@code id} si elle est encore ouverte : faux si elle a déjà été décidée.
     *
     * @param transactionId transaction de renouvellement (acceptation) ou de non-renouvellement (refus), sinon nul
     */
    boolean close(UUID id, RenewalState state, Instant at, String by, UUID transactionId) {
        if (state == RenewalState.PROPOSED) {
            throw new IllegalArgumentException("Une décision ne rouvre pas une proposition");
        }
        return jdbc.sql("update policy.renewal set state = :state, decided_at = :at, decided_by = :by,"
                        + " transaction_id = :transaction where id = :id and state = 'PROPOSED'")
                .param("state", state.name())
                .param("at", Timestamp.from(at))
                .param("by", by)
                .param("transaction", transactionId)
                .param("id", id)
                .update() == 1;
    }

    private PolicyRenewal map(ResultSet rs, int row) throws SQLException {
        List<Change> changes = new ArrayList<>();
        for (JsonNode change : json.readTree(rs.getString("changes"))) {
            changes.add(new Change(change.get("question").asString(), value(change.get("before")),
                    value(change.get("after"))));
        }
        Timestamp decided = rs.getTimestamp("decided_at");
        return new PolicyRenewal(
                rs.getObject("id", UUID.class),
                rs.getObject("policy_id", UUID.class),
                rs.getInt("term"),
                RenewalState.valueOf(rs.getString("state")),
                RenewalMode.valueOf(rs.getString("mode")),
                rs.getObject("starts_on", LocalDate.class),
                rs.getObject("ends_on", LocalDate.class),
                rs.getString("version_number"),
                rs.getString("plan"),
                strings(rs.getArray("options")),
                new LinkedHashMap<>(json.readValue(rs.getString("inputs"), VALUES)),
                new LinkedHashMap<>(json.readValue(rs.getString("answers"), VALUES)),
                changes,
                json.readValue(rs.getString("price"), SalePrice.class),
                rs.getString("note"),
                rs.getTimestamp("prepared_at").toInstant(),
                rs.getString("prepared_by"),
                decided == null ? null : decided.toInstant(),
                rs.getString("decided_by"),
                rs.getObject("transaction_id", UUID.class));
    }

    private static JsonNode value(JsonNode node) {
        return node == null || node.isNull() ? null : node;
    }

    private static List<String> strings(Array array) throws SQLException {
        return array == null ? List.of() : Arrays.asList((String[]) array.getArray());
    }
}
