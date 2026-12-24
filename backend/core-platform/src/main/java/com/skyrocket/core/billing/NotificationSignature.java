package com.skyrocket.core.billing;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.time.Duration;
import java.time.Instant;
import java.util.HexFormat;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/**
 * Signature des notifications de l'opérateur : en-têtes {@code Skyrocket-Timestamp} (secondes depuis l'époque) et
 * {@code Skyrocket-Signature: v1=<hex>}, HMAC-SHA256 du secret partagé sur {@code timestamp + "." + corps}. La
 * vérification compare en temps constant et refuse un horodatage hors de la tolérance (rejeu tardif).
 */
public final class NotificationSignature {

    public static final String TIMESTAMP_HEADER = "Skyrocket-Timestamp";
    public static final String SIGNATURE_HEADER = "Skyrocket-Signature";
    private static final String SCHEME = "v1=";

    private NotificationSignature() {}

    /** Valeur de {@code Skyrocket-Signature} pour ce corps et cet horodatage. */
    public static String sign(String secret, long timestamp, String body) {
        return SCHEME + HexFormat.of().formatHex(mac(secret, timestamp, body.getBytes(StandardCharsets.UTF_8)));
    }

    /** Vrai si la signature est celle du secret pour ce corps, et l'horodatage à moins de {@code tolerance}. */
    public static boolean verify(String secret, String timestamp, String signature, byte[] body, Instant now,
            Duration tolerance) {
        if (secret == null || secret.isBlank() || timestamp == null || signature == null
                || !signature.startsWith(SCHEME) || !timestamp.matches("\\d{1,12}")) {
            return false;
        }
        long seconds = Long.parseLong(timestamp);
        if (Duration.between(Instant.ofEpochSecond(seconds), now).abs().compareTo(tolerance) > 0) {
            return false;
        }
        byte[] expected = mac(secret, seconds, body);
        byte[] given;
        try {
            given = HexFormat.of().parseHex(signature.substring(SCHEME.length()));
        } catch (IllegalArgumentException notHex) {
            return false;
        }
        return MessageDigest.isEqual(expected, given);
    }

    private static byte[] mac(String secret, long timestamp, byte[] body) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            mac.update((timestamp + ".").getBytes(StandardCharsets.UTF_8));
            return mac.doFinal(body);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("HMAC-SHA256 indisponible", e);
        }
    }
}
