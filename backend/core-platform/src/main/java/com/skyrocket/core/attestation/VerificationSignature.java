package com.skyrocket.core.attestation;

import com.skyrocket.kernel.error.BusinessException;
import com.skyrocket.kernel.error.ErrorCode;
import com.skyrocket.kernel.error.LocalizedMessage;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.Base64;
import java.util.UUID;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.stereotype.Component;

/**
 * Signature de l'adresse de vérification d'une attestation : HMAC-SHA256 de son identifiant, 16 premiers octets en
 * base64url sans remplissage (22 caractères). Elle rend l'adresse impossible à deviner : sans elle, la vérification
 * publique répond comme pour une attestation inconnue.
 */
@Component
class VerificationSignature {

    private static final String HMAC = "HmacSHA256";
    private static final int LENGTH = 16;

    private final SecretKeySpec key;

    VerificationSignature(AttestationProperties properties) {
        this.key = key(properties.verificationKey());
    }

    private static SecretKeySpec key(String encoded) {
        if (encoded == null || encoded.isBlank()) {
            return null;
        }
        byte[] bytes = Base64.getDecoder().decode(encoded.trim());
        if (bytes.length < 32) {
            throw new IllegalStateException("skyrocket.attestation.verification-key : 32 octets au moins sont requis");
        }
        return new SecretKeySpec(bytes, HMAC);
    }

    /** 503 {@code ATTESTATION_UNAVAILABLE} sans clé. */
    void requireAvailable() {
        if (key == null) {
            throw new BusinessException(ErrorCode.ATTESTATION_UNAVAILABLE, LocalizedMessage.of(
                    "La délivrance des attestations n'est pas configurée (clé de vérification absente) : le contrat ne"
                            + " peut pas être émis.",
                    "Certificate issuance is not configured (verification key missing): the policy cannot be"
                            + " issued."));
        }
    }

    /** Signature de l'identifiant ; 503 sans clé. */
    String sign(UUID id) {
        requireAvailable();
        try {
            Mac mac = Mac.getInstance(HMAC);
            mac.init(key);
            byte[] digest = mac.doFinal(id.toString().getBytes(StandardCharsets.US_ASCII));
            return Base64.getUrlEncoder().withoutPadding().encodeToString(Arrays.copyOf(digest, LENGTH));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    /** Vrai si {@code signature} est celle de l'identifiant (comparaison à temps constant) ; faux sans clé. */
    boolean matches(UUID id, String signature) {
        if (key == null || signature == null || signature.isEmpty()) {
            return false;
        }
        return MessageDigest.isEqual(sign(id).getBytes(StandardCharsets.US_ASCII),
                signature.getBytes(StandardCharsets.UTF_8));
    }
}
