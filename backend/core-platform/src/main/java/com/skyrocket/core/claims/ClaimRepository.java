package com.skyrocket.core.claims;

import com.skyrocket.core.claims.ClaimDeclarationInput.ThirdParty;
import com.skyrocket.core.claims.ClaimDeclarationInput.Victim;
import com.skyrocket.core.claims.ClaimDeclarationInput.Witness;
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
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

/** Sinistres du locataire courant (isolation par RLS), leur numérotation et leurs changements d'état. */
@Repository
class ClaimRepository {

    private static final String COLUMNS = "id, number, policy_id, policy_number, party_id, party_name, product_code,"
            + " version_number, nature, occurred_at, declared_at, declared_by, channel, place, latitude, longitude,"
            + " circumstances, police_report, amicable_report, driver_name, driver_licence_valid, usage_as_declared,"
            + " third_parties::text as third_parties, victims::text as victims, witnesses::text as witnesses, status,"
            + " checks::text as checks, rejection_reason, decision_motive, decided_by, decided_at, version";
    private static final TypeReference<List<ThirdParty>> THIRD_PARTIES = new TypeReference<>() {};
    private static final TypeReference<List<Victim>> VICTIMS = new TypeReference<>() {};
    private static final TypeReference<List<Witness>> WITNESSES = new TypeReference<>() {};
    private static final TypeReference<List<CoverageCheck>> CHECKS = new TypeReference<>() {};

    private final JdbcClient jdbc;
    private final ObjectMapper json;

    ClaimRepository(JdbcClient jdbc, ObjectMapper json) {
        this.jdbc = jdbc;
        this.json = json;
    }

    /** Numéro suivant de l'année pour le locataire courant : SIN-2027-000001, puis 000002… */
    String nextNumber(int year) {
        int last = jdbc.sql("insert into claims.counter (tenant_id, year, last) values (:tenant, :year, 1)"
                        + " on conflict (tenant_id, year) do update set last = claims.counter.last + 1"
                        + " returning last")
                .param("tenant", TenantContext.require())
                .param("year", year)
                .query(Integer.class)
                .single();
        return "SIN-%d-%06d".formatted(year, last);
    }

    UUID insert(Claim claim) {
        return jdbc.sql("""
                        insert into claims.claim (tenant_id, number, policy_id, policy_number, party_id, party_name,
                          product_code, version_number, nature, occurred_at, declared_at, declared_by, channel, place,
                          latitude, longitude, circumstances, police_report, amicable_report, driver_name,
                          driver_licence_valid, usage_as_declared, third_parties, victims, witnesses, status, checks,
                          decided_by, decided_at)
                        values (:tenant, :number, :policyId, :policyNumber, :partyId, :partyName, :productCode,
                          :versionNumber, :nature, :occurredAt, :declaredAt, :declaredBy, :channel, :place, :latitude,
                          :longitude, :circumstances, :policeReport, :amicableReport, :driverName, :driverLicenceValid,
                          :usageAsDeclared, cast(:thirdParties as jsonb), cast(:victims as jsonb),
                          cast(:witnesses as jsonb), :status, cast(:checks as jsonb), :decidedBy, :decidedAt)
                        returning id
                        """)
                .param("tenant", TenantContext.require())
                .param("number", claim.number())
                .param("policyId", claim.policyId())
                .param("policyNumber", claim.policyNumber())
                .param("partyId", claim.partyId())
                .param("partyName", claim.partyName())
                .param("productCode", claim.productCode())
                .param("versionNumber", claim.versionNumber())
                .param("nature", claim.nature().name())
                .param("occurredAt", Timestamp.from(claim.occurredAt()))
                .param("declaredAt", Timestamp.from(claim.declaredAt()))
                .param("declaredBy", claim.declaredBy())
                .param("channel", claim.channel())
                .param("place", claim.place())
                .param("latitude", claim.latitude())
                .param("longitude", claim.longitude())
                .param("circumstances", claim.circumstances())
                .param("policeReport", claim.policeReport())
                .param("amicableReport", claim.amicableReport())
                .param("driverName", claim.driverName())
                .param("driverLicenceValid", claim.driverLicenceValid())
                .param("usageAsDeclared", claim.usageAsDeclared())
                .param("thirdParties", json.writeValueAsString(claim.thirdParties()))
                .param("victims", json.writeValueAsString(claim.victims()))
                .param("witnesses", json.writeValueAsString(claim.witnesses()))
                .param("status", claim.status().name())
                .param("checks", json.writeValueAsString(claim.checks()))
                .param("decidedBy", claim.decidedBy())
                .param("decidedAt", claim.decidedAt() == null ? null : Timestamp.from(claim.decidedAt()))
                .query(UUID.class)
                .single();
    }

    Optional<Claim> find(UUID id) {
        return jdbc.sql("select " + COLUMNS + " from claims.claim where id = :id")
                .param("id", id)
                .query(this::claim)
                .optional();
    }

    /** Sinistres du filtre, les plus récents d'abord ; {@code declaredBy} restreint aux sinistres d'un déclarant. */
    List<Claim> list(ClaimFilter filter, String declaredBy, int limit, UUID after) {
        return jdbc.sql("select " + COLUMNS + " from claims.claim"
                        + " where (cast(:status as text) is null or status = :status)"
                        + "   and (cast(:policy as uuid) is null or policy_id = :policy)"
                        + "   and (cast(:number as text) is null or number = :number)"
                        + "   and (cast(:declaredBy as text) is null or declared_by = :declaredBy)"
                        + "   and (cast(:after as uuid) is null or id < :after)"
                        + " order by id desc limit :limit")
                .param("status", filter.status() == null ? null : filter.status().name())
                .param("policy", filter.policyId())
                .param("number", filter.number())
                .param("declaredBy", declaredBy)
                .param("after", after)
                .param("limit", limit)
                .query(this::claim)
                .list();
    }

    /**
     * Décision sur le sinistre lu à la version {@code version} : faux s'il a changé entre-temps. La mise à jour
     * verrouille la ligne : une seconde décision concurrente attend la première, puis ne trouve plus la version.
     */
    boolean decide(UUID id, long version, ClaimStatus status, RejectionReason reason, String motive, String by,
            Instant at) {
        return jdbc.sql("update claims.claim set status = :status, rejection_reason = :reason,"
                        + " decision_motive = :motive, decided_by = :by, decided_at = :at, version = version + 1"
                        + " where id = :id and version = :version")
                .param("status", status.name())
                .param("reason", reason == null ? null : reason.name())
                .param("motive", motive)
                .param("by", by)
                .param("at", Timestamp.from(at))
                .param("id", id)
                .param("version", version)
                .update() == 1;
    }

    void transition(UUID claimId, ClaimTransition transition) {
        jdbc.sql("insert into claims.claim_transition (tenant_id, claim_id, from_status, to_status, at, by_user,"
                        + " automatic, reason) values (:tenant, :claim, :from, :to, :at, :by, :automatic, :reason)")
                .param("tenant", TenantContext.require())
                .param("claim", claimId)
                .param("from", transition.from() == null ? null : transition.from().name())
                .param("to", transition.to().name())
                .param("at", Timestamp.from(transition.at()))
                .param("by", transition.by())
                .param("automatic", transition.automatic())
                .param("reason", transition.reason())
                .update();
    }

    List<ClaimTransition> transitions(UUID claimId) {
        return jdbc.sql("select from_status, to_status, at, by_user, automatic, reason from claims.claim_transition"
                        + " where claim_id = :claim order by id")
                .param("claim", claimId)
                .query((rs, row) -> new ClaimTransition(
                        rs.getString("from_status") == null ? null : ClaimStatus.valueOf(rs.getString("from_status")),
                        ClaimStatus.valueOf(rs.getString("to_status")),
                        rs.getTimestamp("at").toInstant(),
                        rs.getString("by_user"),
                        rs.getBoolean("automatic"),
                        rs.getString("reason")))
                .list();
    }

    private Claim claim(ResultSet rs, int row) throws SQLException {
        String reason = rs.getString("rejection_reason");
        return new Claim(
                rs.getObject("id", UUID.class),
                rs.getString("number"),
                rs.getObject("policy_id", UUID.class),
                rs.getString("policy_number"),
                rs.getObject("party_id", UUID.class),
                rs.getString("party_name"),
                rs.getString("product_code"),
                rs.getString("version_number"),
                ClaimNature.valueOf(rs.getString("nature")),
                rs.getTimestamp("occurred_at").toInstant(),
                rs.getTimestamp("declared_at").toInstant(),
                rs.getString("declared_by"),
                rs.getString("channel"),
                rs.getString("place"),
                rs.getBigDecimal("latitude"),
                rs.getBigDecimal("longitude"),
                rs.getString("circumstances"),
                rs.getString("police_report"),
                rs.getBoolean("amicable_report"),
                rs.getString("driver_name"),
                rs.getObject("driver_licence_valid", Boolean.class),
                rs.getObject("usage_as_declared", Boolean.class),
                json.readValue(rs.getString("third_parties"), THIRD_PARTIES),
                json.readValue(rs.getString("victims"), VICTIMS),
                json.readValue(rs.getString("witnesses"), WITNESSES),
                ClaimStatus.valueOf(rs.getString("status")),
                json.readValue(rs.getString("checks"), CHECKS),
                reason == null ? null : RejectionReason.valueOf(reason),
                rs.getString("decision_motive"),
                rs.getString("decided_by"),
                rs.getTimestamp("decided_at") == null ? null : rs.getTimestamp("decided_at").toInstant(),
                rs.getLong("version"));
    }
}
