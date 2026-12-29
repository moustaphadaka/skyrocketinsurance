package com.skyrocket.core.portal;

import com.skyrocket.core.common.tenancy.TenantContext;
import com.skyrocket.core.messaging.MessageChannel;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** Défis de connexion ({@code portal.sign_in_challenge}, isolés par locataire). */
@Repository
class ChallengeRepository {

    enum Status { PENDING, VERIFIED, LOCKED, REPLACED }

    record Stored(UUID id, String phone, String codeHash, Status status, int attempts, boolean known,
            Instant createdAt, Instant expiresAt) {}

    private static final String COLUMNS = "id, phone, code_hash, status, attempts, known, created_at, expires_at";

    private final JdbcClient jdbc;

    ChallengeRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** Sérialise les demandes de code d'un même numéro jusqu'à la fin de la transaction. */
    void lock(String phone) {
        jdbc.sql("select pg_advisory_xact_lock(hashtextextended(:key, 0))")
                .param("key", "portal.sign_in:" + TenantContext.require() + ":" + phone)
                .query(Object.class)
                .optional();
    }

    /** Dates de création des défis de ce numéro depuis {@code since}, du plus ancien au plus récent. */
    List<Instant> sentTo(String phone, Instant since) {
        return jdbc.sql("select created_at from portal.sign_in_challenge where phone = :phone and created_at > :since"
                        + " order by created_at")
                .param("phone", phone)
                .param("since", Timestamp.from(since))
                .query((rs, row) -> rs.getTimestamp(1).toInstant())
                .list();
    }

    /** Dates de création des défis demandés depuis cette adresse depuis {@code since}, du plus ancien au plus récent. */
    List<Instant> requestedFrom(String ipHash, Instant since) {
        return jdbc.sql("select created_at from portal.sign_in_challenge where ip_hash = :ip and created_at > :since"
                        + " order by created_at")
                .param("ip", ipHash)
                .param("since", Timestamp.from(since))
                .query((rs, row) -> rs.getTimestamp(1).toInstant())
                .list();
    }

    void replacePending(String phone) {
        jdbc.sql("update portal.sign_in_challenge set status = 'REPLACED' where phone = :phone and status = 'PENDING'")
                .param("phone", phone)
                .update();
    }

    UUID insert(String phone, String ipHash, Instant now, Instant expiresAt) {
        return jdbc.sql("""
                        insert into portal.sign_in_challenge (tenant_id, phone, ip_hash, created_at, expires_at)
                        values (:tenant, :phone, :ip, :now, :expires) returning id
                        """)
                .param("tenant", TenantContext.require())
                .param("phone", phone)
                .param("ip", ipHash)
                .param("now", Timestamp.from(now))
                .param("expires", Timestamp.from(expiresAt))
                .query(UUID.class)
                .single();
    }

    void codeHash(UUID id, String hash) {
        jdbc.sql("update portal.sign_in_challenge set code_hash = :hash where id = :id")
                .param("id", id)
                .param("hash", hash)
                .update();
    }

    /** Client trouvé (ou non) et canal du code. */
    void known(UUID id, boolean known, MessageChannel channel) {
        jdbc.sql("update portal.sign_in_challenge set known = :known, channel = :channel where id = :id")
                .param("id", id)
                .param("known", known)
                .param("channel", channel == null ? null : channel.name())
                .update();
    }

    void resolved(UUID id, Instant at) {
        jdbc.sql("update portal.sign_in_challenge set resolved_at = :at where id = :id")
                .param("id", id)
                .param("at", Timestamp.from(at))
                .update();
    }

    Optional<Stored> findForUpdate(UUID id) {
        return jdbc.sql("select " + COLUMNS + " from portal.sign_in_challenge where id = :id for update")
                .param("id", id)
                .query(ChallengeRepository::stored)
                .optional();
    }

    void attempt(UUID id, int attempts, Status status, Instant verifiedAt) {
        jdbc.sql("""
                        update portal.sign_in_challenge set attempts = :attempts, status = :status, verified_at = :verified
                        where id = :id
                        """)
                .param("id", id)
                .param("attempts", attempts)
                .param("status", status.name())
                .param("verified", verifiedAt == null ? null : Timestamp.from(verifiedAt))
                .update();
    }

    private static Stored stored(ResultSet rs, int row) throws SQLException {
        return new Stored(rs.getObject("id", UUID.class), rs.getString("phone"), rs.getString("code_hash"),
                Status.valueOf(rs.getString("status")), rs.getInt("attempts"), rs.getBoolean("known"),
                rs.getTimestamp("created_at").toInstant(), rs.getTimestamp("expires_at").toInstant());
    }
}
