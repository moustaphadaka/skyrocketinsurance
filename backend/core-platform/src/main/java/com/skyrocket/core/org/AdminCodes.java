package com.skyrocket.core.org;

import com.skyrocket.core.audit.AuditRecord;
import com.skyrocket.core.audit.AuditTrail;
import com.skyrocket.core.common.security.Actor;
import com.skyrocket.kernel.error.BusinessException;
import com.skyrocket.kernel.error.ErrorCode;
import com.skyrocket.kernel.error.LocalizedMessage;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Base64;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Codes de validation des administrateurs : empreinte BCrypt (coût 12) de l'hexadécimal de
 * {@code HMAC-SHA256(clé, locataire:identifiant:code)} (le code n'est jamais conservé) et table
 * {@code org.admin_validation_code}. Un code faux est compté dans sa propre transaction, validée même si l'action
 * appelante est annulée.
 */
@Component
class AdminCodes {

    private static final String HMAC = "HmacSHA256";

    private final AdminValidationProperties properties;
    private final JdbcClient jdbc;
    private final TransactionTemplate requiresNew;
    private final AuditTrail audit;
    private final Clock clock;
    private final SecretKeySpec key;
    private final BCryptPasswordEncoder bcrypt = new BCryptPasswordEncoder(12);

    @Autowired
    AdminCodes(AdminValidationProperties properties, JdbcClient jdbc, PlatformTransactionManager transactions,
            AuditTrail audit) {
        this(properties, jdbc, transactions, audit, Clock.systemUTC());
    }

    AdminCodes(AdminValidationProperties properties, JdbcClient jdbc, PlatformTransactionManager transactions,
            AuditTrail audit, Clock clock) {
        this.properties = properties;
        this.jdbc = jdbc;
        this.audit = audit;
        this.clock = clock;
        this.key = key(properties.codeKey());
        if (transactions == null) {
            this.requiresNew = null;
        } else {
            this.requiresNew = new TransactionTemplate(transactions);
            this.requiresNew.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        }
    }

    private static SecretKeySpec key(String encoded) {
        if (encoded == null || encoded.isBlank()) {
            return null;
        }
        byte[] bytes = Base64.getDecoder().decode(encoded.trim());
        if (bytes.length < 32) {
            throw new IllegalStateException("skyrocket.admin-validation.code-key : 32 octets au moins sont requis");
        }
        return new SecretKeySpec(bytes, HMAC);
    }

    /** 503 {@code ADMIN_VALIDATION_UNAVAILABLE} sans clé. */
    void requireAvailable() {
        if (key == null) {
            throw new BusinessException(ErrorCode.ADMIN_VALIDATION_UNAVAILABLE, LocalizedMessage.of(
                    "La validation au nom d'un autre n'est pas configurée (clé des codes absente).",
                    "On-behalf validation is not configured (code key missing)."));
        }
    }

    int maxAttempts() {
        return properties.maxAttempts();
    }

    Instant now() {
        return Instant.now(clock).truncatedTo(ChronoUnit.MICROS);
    }

    String hash(UUID tenant, String username, String code) {
        return bcrypt.encode(hmac(tenant, username, code));
    }

    boolean matches(StoredCode stored, UUID tenant, String code) {
        return bcrypt.matches(hmac(tenant, stored.username(), code), stored.codeHash());
    }

    private String hmac(UUID tenant, String username, String code) {
        requireAvailable();
        try {
            Mac mac = Mac.getInstance(HMAC);
            mac.init(key);
            return HexFormat.of().formatHex(
                    mac.doFinal((tenant + ":" + username + ":" + code).getBytes(StandardCharsets.UTF_8)));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("HMAC-SHA256 indisponible", e);
        }
    }

    Optional<StoredCode> find(UUID tenant, String username) {
        return jdbc.sql("select id, username, code_hash, failed_attempts, locked_until, updated_at"
                        + " from org.admin_validation_code where tenant_id = :tenant and username = :username")
                .param("tenant", tenant)
                .param("username", username)
                .query(AdminCodes::code)
                .optional();
    }

    UUID insert(UUID tenant, String username, String codeHash, Instant at) {
        return jdbc.sql("insert into org.admin_validation_code (tenant_id, username, code_hash, created_at, updated_at,"
                        + " updated_by) values (:tenant, :username, :hash, :at, :at, :username) returning id")
                .param("tenant", tenant)
                .param("username", username)
                .param("hash", codeHash)
                .param("at", Timestamp.from(at))
                .query(UUID.class)
                .single();
    }

    /** Nouvelle empreinte, compteur remis à zéro et blocage levé. */
    void replace(UUID id, String codeHash, Instant at, String by) {
        jdbc.sql("update org.admin_validation_code set code_hash = :hash, failed_attempts = 0, locked_until = null,"
                        + " updated_at = :at, updated_by = :by where id = :id")
                .param("hash", codeHash)
                .param("at", Timestamp.from(at))
                .param("by", by)
                .param("id", id)
                .update();
    }

    /**
     * Réserve un essai avant de comparer le code, dans sa propre transaction : l'essai compte d'avance comme un code
     * faux, tant que le code n'est pas bloqué et que moins de {@code maxAttempts} essais sont comptés. Des essais
     * simultanés ne comparent donc jamais plus de {@code maxAttempts} codes avant le blocage. Sans réservation,
     * {@link Attempt#lockedUntil()} donne la fin du blocage, ou {@code null} si les essais permis sont tous en cours.
     */
    Attempt reserve(StoredCode stored) {
        int max = properties.maxAttempts();
        return requiresNew.execute(status -> {
            jdbc.sql("set local lock_timeout = '5s'").update();
            Instant now = now();
            boolean reserved = jdbc.sql("update org.admin_validation_code set failed_attempts = failed_attempts + 1"
                            + " where id = :id and (locked_until is null or locked_until <= :now)"
                            + " and failed_attempts < :max")
                    .param("id", stored.id())
                    .param("now", Timestamp.from(now))
                    .param("max", max)
                    .update() == 1;
            if (reserved) {
                return new Attempt(true, null);
            }
            Instant lockedUntil = jdbc.sql("select locked_until from org.admin_validation_code where id = :id")
                    .param("id", stored.id())
                    .query((rs, row) -> instant(rs.getTimestamp(1)))
                    .optional()
                    .orElse(null);
            return new Attempt(false, lockedUntil != null && lockedUntil.isAfter(now) ? lockedUntil : null);
        });
    }

    /**
     * Après un bon code, remet le compteur à zéro dans sa propre transaction : l'essai réservé ne compte pas, même si
     * l'action appelante est ensuite annulée (ETag périmé…).
     */
    void release(UUID id) {
        requiresNew.executeWithoutResult(status -> jdbc.sql(
                        "update org.admin_validation_code set failed_attempts = 0 where id = :id")
                .param("id", id)
                .update());
    }

    void delete(UUID id) {
        jdbc.sql("delete from org.admin_validation_code where id = :id").param("id", id).update();
    }

    /**
     * Confirme un code faux dont l'essai est réservé ({@link #reserve}), dans sa propre transaction (validée même si
     * l'appelant est annulé), et l'audite ; quand le compteur atteint {@code maxAttempts}, bloque le code pour
     * {@code lockDuration} et remet le compteur à zéro.
     * L'appelant n'a encore rien écrit au journal : la tête de chaîne de l'audit, verrouillée ici, serait sinon
     * tenue par sa transaction ({@code lock_timeout} borne l'attente si ce n'est pas le cas).
     */
    Failure recordFailure(Actor actor, StoredCode stored) {
        int max = properties.maxAttempts();
        return requiresNew.execute(status -> {
            jdbc.sql("set local lock_timeout = '5s'").update();
            Instant now = now();
            Instant lockEnd = now.plus(properties.lockDuration());
            Failure failure = jdbc.sql("update org.admin_validation_code set"
                            + " locked_until = case when failed_attempts >= :max then :lockEnd else locked_until end,"
                            + " failed_attempts = case when failed_attempts >= :max then 0 else failed_attempts end"
                            + " where id = :id returning failed_attempts, locked_until")
                    .param("max", max)
                    .param("lockEnd", Timestamp.from(lockEnd))
                    .param("id", stored.id())
                    .query((rs, row) -> {
                        Instant lockedUntil = instant(rs.getTimestamp(2));
                        boolean locked = lockedUntil != null && lockedUntil.isAfter(now);
                        return new Failure(locked ? 0 : max - rs.getInt(1), locked ? lockedUntil : null);
                    })
                    .single();
            Map<String, Object> details = new LinkedHashMap<>();
            details.put("attemptsLeft", failure.attemptsLeft());
            details.put("locked", failure.lockedUntil() != null);
            audit.record(new AuditRecord("admin_code.failed", AdminCodeService.OBJECT_TYPE, stored.id(),
                    stored.username(), actor, details));
            return failure;
        });
    }

    private static StoredCode code(ResultSet rs, int row) throws SQLException {
        return new StoredCode(rs.getObject("id", UUID.class), rs.getString("username"), rs.getString("code_hash"),
                rs.getInt("failed_attempts"), instant(rs.getTimestamp("locked_until")),
                instant(rs.getTimestamp("updated_at")));
    }

    private static Instant instant(Timestamp timestamp) {
        return timestamp == null ? null : timestamp.toInstant();
    }

    /** Essai réservé, ou refusé : bloqué jusqu'à {@code lockedUntil}, ou essais permis tous en cours ({@code null}). */
    record Attempt(boolean reserved, Instant lockedUntil) {
    }

    record StoredCode(UUID id, String username, String codeHash, int failedAttempts, Instant lockedUntil,
            Instant updatedAt) {

        boolean lockedAt(Instant now) {
            return lockedUntil != null && lockedUntil.isAfter(now);
        }

        @Override
        public String toString() {
            return "StoredCode[id=" + id + ", username=" + username + ", failedAttempts=" + failedAttempts + "]";
        }
    }

    /** Code faux compté : essais restants avant blocage, et fin du blocage s'il vient d'être posé. */
    record Failure(int attemptsLeft, Instant lockedUntil) {}
}
