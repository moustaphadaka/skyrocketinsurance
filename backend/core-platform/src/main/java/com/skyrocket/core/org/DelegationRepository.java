package com.skyrocket.core.org;

import com.skyrocket.core.common.tenancy.TenantContext;
import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.JsonNodeFactory;
import tools.jackson.databind.node.ObjectNode;

/** Délégations et conventions du locataire courant (RLS). Les montants des pouvoirs sont stockés en texte. */
@Repository
class DelegationRepository {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final String COLUMNS =
            "id, holder_type, holder, valid_from, powers::text as powers, status, proposed_by, proposed_at, decided_by,"
                    + " decided_at, reason, on_behalf_reason, commission::text as commission";

    private final JdbcClient jdbc;

    DelegationRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** Délégation en vigueur à la date : la dernière approuvée dont la date d'effet est passée. */
    Optional<Delegation> effective(HolderType type, String holder, LocalDate date) {
        return jdbc.sql("select " + COLUMNS + " from org.delegation"
                        + " where holder_type = :type and holder = :holder and status = 'APPROVED' and valid_from <= :date"
                        + " order by valid_from desc, decided_at desc, id desc limit 1")
                .param("type", type.name())
                .param("holder", holder)
                .param("date", date)
                .query(DelegationRepository::delegation)
                .optional();
    }

    /** Historique du titulaire, le plus récent d'abord. */
    List<Delegation> history(HolderType type, String holder) {
        return jdbc.sql("select " + COLUMNS + " from org.delegation where holder_type = :type and holder = :holder"
                        + " order by valid_from desc, proposed_at desc, id desc")
                .param("type", type.name())
                .param("holder", holder)
                .query(DelegationRepository::delegation)
                .list();
    }

    /** Toutes les délégations du locataire, les plus récentes d'abord. */
    List<Delegation> all() {
        return jdbc.sql("select " + COLUMNS + " from org.delegation order by valid_from desc, proposed_at desc, id desc")
                .query(DelegationRepository::delegation)
                .list();
    }

    /** Propositions en attente du titulaire, par date d'effet. */
    List<Delegation> pending(HolderType type, String holder) {
        return jdbc.sql("select " + COLUMNS + " from org.delegation"
                        + " where holder_type = :type and holder = :holder and status = 'PENDING'"
                        + " order by valid_from, proposed_at, id")
                .param("type", type.name())
                .param("holder", holder)
                .query(DelegationRepository::delegation)
                .list();
    }

    Optional<Delegation> find(UUID id) {
        return jdbc.sql("select " + COLUMNS + " from org.delegation where id = :id")
                .param("id", id)
                .query(DelegationRepository::delegation)
                .optional();
    }

    /** Enregistre une proposition ({@code PENDING}). */
    Delegation insert(HolderType type, String holder, LocalDate validFrom, Powers powers, CommissionTerms commission,
            String proposedBy) {
        return jdbc.sql("insert into org.delegation (tenant_id, holder_type, holder, valid_from, powers, commission,"
                        + " proposed_by) values (:tenant, :type, :holder, :validFrom, cast(:powers as jsonb),"
                        + " cast(:commission as jsonb), :by) returning " + COLUMNS)
                .param("tenant", TenantContext.require())
                .param("type", type.name())
                .param("holder", holder)
                .param("validFrom", validFrom)
                .param("powers", write(powers))
                .param("commission", commission == null ? null : write(commission))
                .param("by", proposedBy)
                .query(DelegationRepository::delegation)
                .single();
    }

    /** Décide une proposition encore en attente ; vide si elle ne l'est plus. */
    Optional<Delegation> decide(UUID id, DelegationStatus status, String by, String reason, String onBehalfReason) {
        return jdbc.sql("update org.delegation set status = :status, decided_by = :by, decided_at = now(), reason = :reason,"
                        + " on_behalf_reason = :onBehalfReason where id = :id and status = 'PENDING' returning " + COLUMNS)
                .param("status", status.name())
                .param("by", by)
                .param("reason", reason)
                .param("onBehalfReason", onBehalfReason)
                .param("id", id)
                .query(DelegationRepository::delegation)
                .optional();
    }

    List<DelegationAgreement> agreements() {
        return jdbc.sql(AGREEMENT_SELECT + " order by a.code").query(DelegationRepository::agreement).list();
    }

    Optional<DelegationAgreement> agreement(String code) {
        return jdbc.sql(AGREEMENT_SELECT + " where a.code = :code")
                .param("code", code)
                .query(DelegationRepository::agreement)
                .optional();
    }

    /** Conventions dont l'entité légale est le distributeur. */
    List<DelegationAgreement> agreementsOfDistributor(String legalEntity) {
        return jdbc.sql(AGREEMENT_SELECT + " where d.code = :entity order by a.code")
                .param("entity", legalEntity)
                .query(DelegationRepository::agreement)
                .list();
    }

    private static final String AGREEMENT_SELECT =
            "select a.id, a.code, a.reference, c.code as carrier, d.code as distributor, a.signed_on,"
                    + " a.commission_percent, a.remittance_days, a.bordereau_frequency"
                    + " from org.delegation_agreement a"
                    + " join org.legal_entity c on c.tenant_id = a.tenant_id and c.id = a.carrier_id"
                    + " join org.legal_entity d on d.tenant_id = a.tenant_id and d.id = a.distributor_id";

    private static DelegationAgreement agreement(ResultSet rs, int row) throws SQLException {
        return new DelegationAgreement(
                rs.getObject("id", UUID.class),
                rs.getString("code"),
                rs.getString("reference"),
                rs.getString("carrier"),
                rs.getString("distributor"),
                rs.getObject("signed_on", LocalDate.class),
                rs.getBigDecimal("commission_percent"),
                rs.getInt("remittance_days"),
                rs.getString("bordereau_frequency"));
    }

    private static Delegation delegation(ResultSet rs, int row) throws SQLException {
        return new Delegation(
                rs.getObject("id", UUID.class),
                HolderType.valueOf(rs.getString("holder_type")),
                rs.getString("holder"),
                rs.getObject("valid_from", LocalDate.class),
                read(rs.getString("powers")),
                DelegationStatus.valueOf(rs.getString("status")),
                rs.getString("proposed_by"),
                instant(rs.getTimestamp("proposed_at")),
                rs.getString("decided_by"),
                instant(rs.getTimestamp("decided_at")),
                rs.getString("reason"),
                rs.getString("on_behalf_reason"),
                commission(rs.getString("commission")));
    }

    /** Règle de commission stockée ; nulle sans règle. */
    static CommissionTerms commission(String json) {
        if (json == null) {
            return null;
        }
        return new CommissionTerms(CommissionAcquisition.valueOf(JSON.readTree(json).path("acquisition").asString()));
    }

    static String write(CommissionTerms commission) {
        return JSON.writeValueAsString(JsonNodeFactory.instance.objectNode()
                .put("acquisition", commission.acquisition().name()));
    }

    private static Instant instant(Timestamp timestamp) {
        return timestamp == null ? null : timestamp.toInstant();
    }

    /** Pouvoirs lus du JSON stocké ; les montants sont du texte (ou des nombres), absents s'ils sont sans limite. */
    static Powers read(String json) {
        JsonNode node = JSON.readTree(json);
        Set<String> products = new LinkedHashSet<>();
        node.path("products").forEach(product -> products.add(product.asString()));
        return new Powers(
                products,
                decimal(node.path("maxSumInsured")),
                decimal(node.path("maxDiscountPercent")),
                node.path("referralLevel").asInt(0),
                node.path("canIssue").asBoolean(false),
                node.path("canCancel").asBoolean(false),
                decimal(node.path("maxClaimPayment")));
    }

    static String write(Powers powers) {
        ObjectNode node = JsonNodeFactory.instance.objectNode();
        List<String> products = new ArrayList<>(new TreeSet<>(powers.products()));
        products.forEach(node.putArray("products")::add);
        put(node, "maxSumInsured", powers.maxSumInsured());
        put(node, "maxDiscountPercent", powers.maxDiscountPercent());
        node.put("referralLevel", powers.referralLevel());
        node.put("canIssue", powers.canIssue());
        node.put("canCancel", powers.canCancel());
        put(node, "maxClaimPayment", powers.maxClaimPayment());
        return JSON.writeValueAsString(node);
    }

    private static void put(ObjectNode node, String field, BigDecimal value) {
        if (value != null) {
            node.put(field, value.toPlainString());
        }
    }

    private static BigDecimal decimal(JsonNode value) {
        if (value.isMissingNode() || value.isNull()) {
            return null;
        }
        return new BigDecimal(value.asString());
    }
}
