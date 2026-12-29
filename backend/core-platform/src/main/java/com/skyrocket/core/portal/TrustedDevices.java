package com.skyrocket.core.portal;

import com.skyrocket.core.common.tenancy.TenantContext;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.util.Base64;
import java.util.HexFormat;
import java.util.Optional;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Appareils de confiance du locataire courant ({@code portal.trusted_device}) : un jeton aléatoire de 32 octets
 * (base64url), rendu une fois, conservé en empreinte SHA-256, valable 90 jours, révocable.
 */
@Component
class TrustedDevices {

    private static final int USER_AGENT_MAX = 200;

    private final JdbcClient jdbc;
    private final PortalProperties properties;
    private final SecureRandom random = new SecureRandom();
    private final Clock clock = Clock.systemUTC();

    TrustedDevices(JdbcClient jdbc, PortalProperties properties) {
        this.jdbc = jdbc;
        this.properties = properties;
    }

    /** Enregistre un appareil pour ce téléphone vérifié ; rend son jeton, qui ne sera plus jamais lisible. */
    @Transactional
    String trust(String phone, String userAgent) {
        byte[] bytes = new byte[32];
        random.nextBytes(bytes);
        String token = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
        Instant now = clock.instant();
        jdbc.sql("""
                        insert into portal.trusted_device (tenant_id, phone, token_hash, user_agent, created_at, expires_at)
                        values (:tenant, :phone, :hash, :agent, :now, :expires)
                        """)
                .param("tenant", TenantContext.require())
                .param("phone", phone)
                .param("hash", hash(token))
                .param("agent", userAgent == null ? null
                        : userAgent.substring(0, Math.min(userAgent.length(), USER_AGENT_MAX)))
                .param("now", Timestamp.from(now))
                .param("expires", Timestamp.from(now.plus(properties.deviceValidity())))
                .update();
        return token;
    }

    /** Téléphone de l'appareil de ce jeton s'il est valable (ni expiré ni révoqué) ; note son dernier usage. */
    @Transactional
    Optional<String> phoneOf(String token) {
        if (token == null || token.isBlank()) {
            return Optional.empty();
        }
        Instant now = clock.instant();
        return jdbc.sql("""
                        update portal.trusted_device set last_used_at = :now
                        where token_hash = :hash and revoked_at is null and expires_at > :now
                        returning phone
                        """)
                .param("hash", hash(token))
                .param("now", Timestamp.from(now))
                .query(String.class)
                .optional();
    }

    /** Révoque l'appareil de ce jeton s'il appartient à ce téléphone ; sans effet sinon. */
    @Transactional
    void revoke(String token, String phone) {
        if (token == null || token.isBlank()) {
            return;
        }
        jdbc.sql("""
                        update portal.trusted_device set revoked_at = :now
                        where token_hash = :hash and phone = :phone and revoked_at is null
                        """)
                .param("hash", hash(token))
                .param("phone", phone)
                .param("now", Timestamp.from(clock.instant()))
                .update();
    }

    static String hash(String token) {
        try {
            return HexFormat.of().formatHex(
                    MessageDigest.getInstance("SHA-256").digest(token.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 indisponible", e);
        }
    }
}
