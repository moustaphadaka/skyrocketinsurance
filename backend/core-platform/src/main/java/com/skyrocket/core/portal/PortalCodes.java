package com.skyrocket.core.portal;

import com.skyrocket.kernel.error.BusinessException;
import com.skyrocket.kernel.error.ErrorCode;
import com.skyrocket.kernel.error.LocalizedMessage;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.HexFormat;
import java.util.UUID;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.stereotype.Component;

/**
 * Codes de connexion : tirage (6 chiffres, {@link SecureRandom}) et condensats {@code HMAC-SHA256(clé, …)} en
 * hexadécimal, du code (lié à son défi) et de l'adresse du client ; ni l'un ni l'autre n'est conservé en clair.
 */
@Component
class PortalCodes {

    private static final String HMAC = "HmacSHA256";

    private final SecretKeySpec key;
    private final SecureRandom random = new SecureRandom();

    PortalCodes(PortalProperties properties) {
        this.key = key(properties.codeKey(), "skyrocket.portal.code-key");
    }

    static SecretKeySpec key(String encoded, String property) {
        if (encoded == null || encoded.isBlank()) {
            return null;
        }
        byte[] bytes = Base64.getDecoder().decode(encoded.trim());
        if (bytes.length < 32) {
            throw new IllegalStateException(property + " : 32 octets au moins sont requis");
        }
        return new SecretKeySpec(bytes, HMAC);
    }

    /** 503 {@code PORTAL_UNAVAILABLE} sans clé. */
    void requireAvailable() {
        if (key == null) {
            throw unavailable();
        }
    }

    static BusinessException unavailable() {
        return new BusinessException(ErrorCode.PORTAL_UNAVAILABLE, LocalizedMessage.of(
                "L'espace client n'est pas configuré (clé absente).", "The customer portal is not configured (key missing)."));
    }

    /** Code à 6 chiffres, zéros de tête compris. */
    String draw() {
        return "%06d".formatted(random.nextInt(1_000_000));
    }

    String hash(UUID challengeId, String code) {
        return hmac("code:" + challengeId + ":" + code);
    }

    /** Condensat de l'adresse du client, pour compter ses demandes sans la conserver. */
    String address(String clientAddress) {
        return hmac("address:" + (clientAddress == null ? "" : clientAddress));
    }

    /** Comparaison à temps constant du code saisi et du condensat conservé. */
    boolean matches(UUID challengeId, String code, String storedHash) {
        if (code == null || storedHash == null) {
            return false;
        }
        return MessageDigest.isEqual(hash(challengeId, code).getBytes(StandardCharsets.US_ASCII),
                storedHash.getBytes(StandardCharsets.US_ASCII));
    }

    private String hmac(String value) {
        requireAvailable();
        try {
            Mac mac = Mac.getInstance(HMAC);
            mac.init(key);
            return HexFormat.of().formatHex(mac.doFinal(value.getBytes(StandardCharsets.UTF_8)));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("HMAC-SHA256 indisponible", e);
        }
    }
}
