package com.skyrocket.core.policy;

import com.skyrocket.core.common.tenancy.TenantContext;
import com.skyrocket.core.product.SalePrice;
import java.sql.Array;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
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

/** Contrats du locataire courant (RLS) et leur numérotation par année. */
@Repository
class PolicyRepository {

    private static final String SUMMARY = "id, number, quote_id, quote_reference, party_id, party_name, product_code,"
            + " version_number, plan, starts_at, ends_on, status, total, currency, issued_at, issued_by";
    private static final String COLUMNS = SUMMARY + ", options, inputs::text as inputs, price::text as price,"
            + " payment_request_id, version";
    private static final TypeReference<Map<String, JsonNode>> INPUTS = new TypeReference<>() {};

    private final JdbcClient jdbc;
    private final ObjectMapper json;

    PolicyRepository(JdbcClient jdbc, ObjectMapper json) {
        this.jdbc = jdbc;
        this.json = json;
    }

    /** Numéro suivant du locataire pour l'année : « POL-2027-000001 ». Atomique : deux appels simultanés diffèrent. */
    String nextNumber(int year) {
        int last = jdbc.sql("insert into policy.counter (tenant_id, year, last) values (:tenant, :year, 1)"
                        + " on conflict (tenant_id, year) do update set last = policy.counter.last + 1"
                        + " returning last")
                .param("tenant", TenantContext.require())
                .param("year", year)
                .query(Integer.class)
                .single();
        return "POL-%d-%06d".formatted(year, last);
    }

    Policy insert(Policy policy) {
        UUID id = jdbc.sql("""
                        insert into policy.policy (tenant_id, number, quote_id, quote_reference, party_id, party_name,
                          product_code, version_number, plan, options, inputs, price, total, currency, starts_at,
                          ends_on, status, issued_at, issued_by, payment_request_id)
                        values (:tenant, :number, :quoteId, :quoteReference, :partyId, :partyName, :productCode,
                          :versionNumber, :plan, :options, cast(:inputs as jsonb), cast(:price as jsonb), :total,
                          :currency, :startsAt, :endsOn, :status, :issuedAt, :issuedBy, :paymentRequestId)
                        returning id
                        """)
                .param("tenant", TenantContext.require())
                .param("number", policy.number())
                .param("quoteId", policy.quoteId())
                .param("quoteReference", policy.quoteReference())
                .param("partyId", policy.partyId())
                .param("partyName", policy.partyName())
                .param("productCode", policy.productCode())
                .param("versionNumber", policy.versionNumber())
                .param("plan", policy.plan())
                .param("options", policy.options().toArray(String[]::new))
                .param("inputs", json.writeValueAsString(policy.inputs()))
                .param("price", json.writeValueAsString(policy.price()))
                .param("total", policy.total())
                .param("currency", policy.currency())
                .param("startsAt", Timestamp.from(policy.startsAt()))
                .param("endsOn", policy.endsOn())
                .param("status", policy.status().name())
                .param("issuedAt", Timestamp.from(policy.issuedAt()))
                .param("issuedBy", policy.issuedBy())
                .param("paymentRequestId", policy.paymentRequestId())
                .query(UUID.class)
                .single();
        return find(id).orElseThrow();
    }

    Optional<Policy> find(UUID id) {
        return jdbc.sql("select " + COLUMNS + " from policy.policy where id = :id")
                .param("id", id)
                .query(this::policy)
                .optional();
    }

    /** Contrats de ces clients, les plus récents d'abord, après le contrat {@code after} (curseur). */
    List<PolicySummary> listForParties(java.util.Set<UUID> parties, int limit, String after) {
        if (parties.isEmpty()) {
            return List.of();
        }
        return jdbc.sql("select " + SUMMARY + " from policy.policy where party_id in (:parties)"
                        + "   and (cast(:after as uuid) is null or id < cast(:after as uuid))"
                        + " order by id desc limit :limit")
                .param("parties", parties)
                .param("after", after)
                .param("limit", limit)
                .query(PolicyRepository::summary)
                .list();
    }

    /** Contrats du filtre, les plus récents d'abord, après le contrat {@code after} (curseur). */
    List<PolicySummary> list(PolicyFilter filter, int limit, String after) {
        return jdbc.sql("select " + SUMMARY + " from policy.policy"
                        + " where (cast(:party as uuid) is null or party_id = :party)"
                        + "   and (cast(:quote as uuid) is null or quote_id = :quote)"
                        + "   and (cast(:after as uuid) is null or id < cast(:after as uuid))"
                        + " order by id desc limit :limit")
                .param("party", filter.partyId())
                .param("quote", filter.quoteId())
                .param("after", after)
                .param("limit", limit)
                .query(PolicyRepository::summary)
                .list();
    }

    private Policy policy(ResultSet rs, int row) throws SQLException {
        return new Policy(
                rs.getObject("id", UUID.class),
                rs.getString("number"),
                rs.getObject("quote_id", UUID.class),
                rs.getString("quote_reference"),
                rs.getObject("party_id", UUID.class),
                rs.getString("party_name"),
                rs.getString("product_code"),
                rs.getString("version_number"),
                rs.getString("plan"),
                strings(rs.getArray("options")),
                new LinkedHashMap<>(json.readValue(rs.getString("inputs"), INPUTS)),
                json.readValue(rs.getString("price"), SalePrice.class),
                instant(rs.getTimestamp("starts_at")),
                rs.getObject("ends_on", LocalDate.class),
                PolicyStatus.valueOf(rs.getString("status")),
                instant(rs.getTimestamp("issued_at")),
                rs.getString("issued_by"),
                rs.getObject("payment_request_id", UUID.class),
                rs.getLong("version"));
    }

    private static PolicySummary summary(ResultSet rs, int row) throws SQLException {
        return new PolicySummary(
                rs.getObject("id", UUID.class),
                rs.getString("number"),
                rs.getObject("quote_id", UUID.class),
                rs.getString("quote_reference"),
                rs.getObject("party_id", UUID.class),
                rs.getString("party_name"),
                rs.getString("product_code"),
                rs.getString("version_number"),
                rs.getString("plan"),
                instant(rs.getTimestamp("starts_at")),
                rs.getObject("ends_on", LocalDate.class),
                PolicyStatus.valueOf(rs.getString("status")),
                rs.getBigDecimal("total"),
                rs.getString("currency"),
                instant(rs.getTimestamp("issued_at")),
                rs.getString("issued_by"));
    }

    private static List<String> strings(Array array) throws SQLException {
        return array == null ? List.of() : Arrays.asList((String[]) array.getArray());
    }

    private static Instant instant(Timestamp timestamp) {
        return timestamp == null ? null : timestamp.toInstant();
    }
}
