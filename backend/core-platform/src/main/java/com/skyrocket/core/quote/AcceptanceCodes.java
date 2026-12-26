package com.skyrocket.core.quote;

import com.skyrocket.core.messaging.MessageChannel;
import com.skyrocket.kernel.error.BusinessException;
import com.skyrocket.kernel.error.ErrorCode;
import com.skyrocket.kernel.error.LocalizedMessage;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.Base64;
import java.util.HexFormat;
import java.util.Optional;
import java.util.UUID;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * Codes d'acceptation : tirage (6 chiffres, {@link SecureRandom}), condensat {@code HMAC-SHA256(clé, devis:code)} en
 * hexadécimal (le code lui-même n'est jamais conservé) et table {@code quote.acceptance_code}.
 */
@Component
class AcceptanceCodes {

    private static final String HMAC = "HmacSHA256";

    private final JdbcClient jdbc;
    private final SecretKeySpec key;
    private final SecureRandom random = new SecureRandom();

    AcceptanceCodes(JdbcClient jdbc, AcceptanceProperties properties) {
        this.jdbc = jdbc;
        this.key = key(properties.codeKey());
    }

    private static SecretKeySpec key(String encoded) {
        if (encoded == null || encoded.isBlank()) {
            return null;
        }
        byte[] bytes = Base64.getDecoder().decode(encoded.trim());
        if (bytes.length < 32) {
            throw new IllegalStateException("skyrocket.acceptance.code-key : 32 octets au moins sont requis");
        }
        return new SecretKeySpec(bytes, HMAC);
    }

    /** 503 {@code ACCEPTANCE_UNAVAILABLE} sans clé. */
    void requireAvailable() {
        if (key == null) {
            throw new BusinessException(ErrorCode.ACCEPTANCE_UNAVAILABLE, LocalizedMessage.of(
                    "L'acceptation par code n'est pas configurée (clé des codes absente).",
                    "Code acceptance is not configured (code key missing)."));
        }
    }

    /** Code à 6 chiffres, zéros de tête compris. */
    String draw() {
        return "%06d".formatted(random.nextInt(1_000_000));
    }

    String hash(UUID quoteId, String code) {
        requireAvailable();
        try {
            Mac mac = Mac.getInstance(HMAC);
            mac.init(key);
            return HexFormat.of().formatHex(mac.doFinal((quoteId + ":" + code).getBytes(StandardCharsets.UTF_8)));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("HMAC-SHA256 indisponible", e);
        }
    }

    /** Comparaison à temps constant du code saisi et du condensat conservé. */
    boolean matches(StoredCode stored, String code) {
        return MessageDigest.isEqual(
                hash(stored.quoteId(), code).getBytes(StandardCharsets.US_ASCII),
                stored.codeHash().getBytes(StandardCharsets.US_ASCII));
    }

    /** Code en attente du devis (expiré ou non). */
    Optional<StoredCode> pending(UUID quoteId) {
        return jdbc.sql("select " + COLUMNS + " from quote.acceptance_code where quote_id = :quote and status = 'PENDING'")
                .param("quote", quoteId)
                .query(AcceptanceCodes::code)
                .optional();
    }

    /** Dernier code envoyé pour le devis, quel que soit son état. */
    Optional<StoredCode> latest(UUID quoteId) {
        return jdbc.sql("select " + COLUMNS + " from quote.acceptance_code where quote_id = :quote"
                        + " order by sent_at desc limit 1")
                .param("quote", quoteId)
                .query(AcceptanceCodes::code)
                .optional();
    }

    /** Envois depuis {@code since} : nombre et plus ancien (null sans envoi). */
    Window sentSince(UUID quoteId, Instant since) {
        return jdbc.sql("select count(*), min(sent_at) from quote.acceptance_code where quote_id = :quote"
                        + " and sent_at > :since")
                .param("quote", quoteId)
                .param("since", Timestamp.from(since))
                .query((rs, row) -> new Window(rs.getInt(1), instant(rs.getTimestamp(2))))
                .single();
    }

    /** Remplace le code en attente du devis, s'il y en a un. */
    void replacePending(UUID quoteId) {
        jdbc.sql("update quote.acceptance_code set status = 'REPLACED' where quote_id = :quote and status = 'PENDING'")
                .param("quote", quoteId)
                .update();
    }

    void insert(UUID tenant, UUID quoteId, MessageChannel channel, String recipient, String codeHash, Instant sentAt,
            String sentBy, Instant expiresAt) {
        jdbc.sql("insert into quote.acceptance_code (tenant_id, quote_id, channel, recipient, code_hash, sent_at,"
                        + " sent_by, expires_at) values (:tenant, :quote, :channel, :recipient, :hash, :sentAt, :sentBy,"
                        + " :expiresAt)")
                .param("tenant", tenant)
                .param("quote", quoteId)
                .param("channel", channel.name())
                .param("recipient", recipient)
                .param("hash", codeHash)
                .param("sentAt", Timestamp.from(sentAt))
                .param("sentBy", sentBy)
                .param("expiresAt", Timestamp.from(expiresAt))
                .update();
    }

    /**
     * Compte un essai faux sur le code s'il est toujours en attente et le verrouille au {@code maxAttempts}-ième ;
     * rend le nombre d'essais, vide si le code n'est plus en attente.
     */
    Optional<Integer> countFailure(UUID codeId, int maxAttempts) {
        return jdbc.sql("update quote.acceptance_code set attempts = attempts + 1,"
                        + " status = case when attempts + 1 >= :max then 'LOCKED' else status end"
                        + " where id = :id and status = 'PENDING' returning attempts")
                .param("max", maxAttempts)
                .param("id", codeId)
                .query((rs, row) -> rs.getInt(1))
                .optional();
    }

    /** Consomme le code s'il est toujours en attente ; faux si une autre requête l'a consommé ou remplacé. */
    boolean use(UUID codeId) {
        return jdbc.sql("update quote.acceptance_code set status = 'USED' where id = :id and status = 'PENDING'")
                .param("id", codeId)
                .update() == 1;
    }

    private static final String COLUMNS = "id, quote_id, channel, recipient, code_hash, sent_at, expires_at, attempts";

    private static StoredCode code(ResultSet rs, int row) throws SQLException {
        return new StoredCode(
                rs.getObject("id", UUID.class),
                rs.getObject("quote_id", UUID.class),
                MessageChannel.valueOf(rs.getString("channel")),
                rs.getString("recipient"),
                rs.getString("code_hash"),
                instant(rs.getTimestamp("sent_at")),
                instant(rs.getTimestamp("expires_at")),
                rs.getInt("attempts"));
    }

    private static Instant instant(Timestamp timestamp) {
        return timestamp == null ? null : timestamp.toInstant();
    }

    record StoredCode(UUID id, UUID quoteId, MessageChannel channel, String recipient, String codeHash, Instant sentAt,
            Instant expiresAt, int attempts) {}

    record Window(int count, Instant oldest) {}
}
