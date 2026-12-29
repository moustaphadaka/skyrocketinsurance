package com.skyrocket.core.attestation;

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

/**
 * Attestations du locataire courant ({@code attestation.attestation}, sous isolation), numérotation par année, et
 * correspondance attestation → locataire ({@code attestation.attestation_lookup}), seule lecture hors locataire, pour la
 * vérification publique.
 */
@Repository
class AttestationRepository {

    private static final String COLUMNS = "id, number, policy_id, policy_number, holder, plate, product, starts_at,"
            + " ends_on, insurer, issued_at, issued_by, revoked_at, revoked_by, revocation_reason, version";

    private final JdbcClient jdbc;

    AttestationRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    String nextNumber(int year) {
        int last = jdbc.sql("insert into attestation.counter (tenant_id, year, last) values (:tenant, :year, 1)"
                        + " on conflict (tenant_id, year) do update set last = attestation.counter.last + 1"
                        + " returning last")
                .param("tenant", TenantContext.require())
                .param("year", year)
                .query(Integer.class)
                .single();
        return "ATT-%d-%06d".formatted(year, last);
    }

    /** Enregistre l'attestation et sa correspondance vers le locataire. */
    Attestation insert(Attestation attestation) {
        UUID tenant = TenantContext.require();
        UUID id = jdbc.sql("""
                        insert into attestation.attestation (tenant_id, number, policy_id, policy_number, holder, plate,
                          product, starts_at, ends_on, insurer, issued_at, issued_by)
                        values (:tenant, :number, :policyId, :policyNumber, :holder, :plate, :product, :startsAt,
                          :endsOn, :insurer, :issuedAt, :issuedBy)
                        returning id
                        """)
                .param("tenant", tenant)
                .param("number", attestation.number())
                .param("policyId", attestation.policyId())
                .param("policyNumber", attestation.policyNumber())
                .param("holder", attestation.holder())
                .param("plate", attestation.plate())
                .param("product", attestation.product())
                .param("startsAt", Timestamp.from(attestation.startsAt()))
                .param("endsOn", attestation.endsOn())
                .param("insurer", attestation.insurer())
                .param("issuedAt", Timestamp.from(attestation.issuedAt()))
                .param("issuedBy", attestation.issuedBy())
                .query(UUID.class)
                .single();
        jdbc.sql("insert into attestation.attestation_lookup (id, tenant_id) values (:id, :tenant)")
                .param("id", id)
                .param("tenant", tenant)
                .update();
        return find(id).orElseThrow();
    }

    Optional<Attestation> find(UUID id) {
        return jdbc.sql("select " + COLUMNS + " from attestation.attestation where id = :id")
                .param("id", id)
                .query(AttestationRepository::attestation)
                .optional();
    }

    Optional<Attestation> findForUpdate(UUID id) {
        return jdbc.sql("select " + COLUMNS + " from attestation.attestation where id = :id for update")
                .param("id", id)
                .query(AttestationRepository::attestation)
                .optional();
    }

    /** Attestation la plus récente du contrat. */
    Optional<Attestation> latestForPolicy(UUID policyId) {
        return jdbc.sql("select " + COLUMNS + " from attestation.attestation where policy_id = :policy"
                        + " order by id desc limit 1")
                .param("policy", policyId)
                .query(AttestationRepository::attestation)
                .optional();
    }

    /**
     * Attestations du contrat encore valides à l'instant {@code at} (sans annulation, ou annulées plus tard),
     * verrouillées pour être annulées à cet instant.
     */
    List<Attestation> revocableFrom(UUID policyId, Instant at) {
        return jdbc.sql("select " + COLUMNS + " from attestation.attestation where policy_id = :policy"
                        + " and (revoked_at is null or revoked_at > :at) order by id for update")
                .param("policy", policyId)
                .param("at", Timestamp.from(at))
                .query(AttestationRepository::attestation)
                .list();
    }

    /** Annulation à compter de l'instant {@code at}, éventuellement à venir ; version incrémentée. */
    void revokeFrom(UUID id, Instant at, String by, String reason) {
        jdbc.sql("update attestation.attestation set revoked_at = :at, revoked_by = :by, revocation_reason = :reason,"
                        + " version = version + 1 where id = :id")
                .param("at", Timestamp.from(at))
                .param("by", by)
                .param("reason", reason)
                .param("id", id)
                .update();
    }

    /** Annule l'attestation encore valide de version {@code version} ; faux si elle a changé entre-temps. */
    boolean revoke(UUID id, long version, Instant at, String by, String reason) {
        return jdbc.sql("update attestation.attestation set revoked_at = :at, revoked_by = :by,"
                        + " revocation_reason = :reason, version = version + 1"
                        + " where id = :id and version = :version and revoked_at is null")
                .param("at", Timestamp.from(at))
                .param("by", by)
                .param("reason", reason)
                .param("id", id)
                .param("version", version)
                .update() == 1;
    }

    /** Locataire de l'attestation, hors isolation. */
    Optional<UUID> tenantOf(UUID id) {
        return jdbc.sql("select tenant_id from attestation.attestation_lookup where id = :id")
                .param("id", id)
                .query(UUID.class)
                .optional();
    }

    private static Attestation attestation(ResultSet rs, int row) throws SQLException {
        Timestamp revokedAt = rs.getTimestamp("revoked_at");
        return new Attestation(rs.getObject("id", UUID.class), rs.getString("number"),
                rs.getObject("policy_id", UUID.class), rs.getString("policy_number"), rs.getString("holder"),
                rs.getString("plate"), rs.getString("product"), rs.getTimestamp("starts_at").toInstant(),
                rs.getObject("ends_on", java.time.LocalDate.class), rs.getString("insurer"),
                rs.getTimestamp("issued_at").toInstant(), rs.getString("issued_by"),
                revokedAt == null ? null : revokedAt.toInstant(), rs.getString("revoked_by"),
                rs.getString("revocation_reason"), rs.getLong("version"));
    }
}
