package com.skyrocket.core.evidence.internal;

import com.skyrocket.kernel.error.BusinessException;
import com.skyrocket.kernel.error.ErrorCode;
import com.skyrocket.kernel.error.LocalizedMessage;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.PrivateKey;
import java.security.PublicKey;
import java.security.SecureRandom;
import java.security.Signature;
import java.security.interfaces.EdECPrivateKey;
import java.security.spec.NamedParameterSpec;
import java.security.spec.PKCS8EncodedKeySpec;
import java.util.Arrays;
import java.util.Base64;

/**
 * Cachet des étapes : signature Ed25519, en base64, de l'empreinte hexadécimale (UTF-8). La clé privée est lue en
 * PKCS#8 base64 ; la clé publique s'en déduit en régénérant la paire à partir des 32 octets de la clé privée.
 * Identifiant de clé : 16 premiers caractères hexadécimaux du SHA-256 de la clé publique X.509 (DER, en base64).
 */
public final class EvidenceSeal {

    public static final String ALGORITHM = "Ed25519";

    private final PrivateKey privateKey;
    private final PublicKey publicKey;
    private final String keyId;

    public EvidenceSeal(String base64Pkcs8) {
        if (base64Pkcs8 == null || base64Pkcs8.isBlank()) {
            privateKey = null;
            publicKey = null;
            keyId = null;
            return;
        }
        try {
            privateKey = KeyFactory.getInstance(ALGORITHM)
                    .generatePrivate(new PKCS8EncodedKeySpec(Base64.getDecoder().decode(base64Pkcs8.strip())));
            publicKey = publicKeyOf((EdECPrivateKey) privateKey);
        } catch (GeneralSecurityException | IllegalArgumentException | ClassCastException e) {
            throw new IllegalStateException("skyrocket.evidence.seal-key n'est pas une clé privée Ed25519 PKCS#8.", e);
        }
        keyId = EvidenceHashes.sha256(publicKey()).substring(0, 16);
    }

    /** Cachet de l'empreinte. */
    public String sign(String hash) {
        PrivateKey key = requireKey();
        try {
            Signature signature = Signature.getInstance(ALGORITHM);
            signature.initSign(key);
            signature.update(hash.getBytes(StandardCharsets.UTF_8));
            return Base64.getEncoder().encodeToString(signature.sign());
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("Cachet Ed25519 impossible", e);
        }
    }

    /** Le cachet correspond-il à l'empreinte ? Faux pour un cachet illisible. */
    public boolean verify(String hash, String seal) {
        requireKey();
        try {
            Signature signature = Signature.getInstance(ALGORITHM);
            signature.initVerify(publicKey);
            signature.update(hash.getBytes(StandardCharsets.UTF_8));
            return signature.verify(Base64.getDecoder().decode(seal));
        } catch (GeneralSecurityException | IllegalArgumentException e) {
            return false;
        }
    }

    public String keyId() {
        requireKey();
        return keyId;
    }

    /** Clé publique X.509 (DER) en base64. */
    public String publicKey() {
        requireKey();
        return Base64.getEncoder().encodeToString(publicKey.getEncoded());
    }

    private PrivateKey requireKey() {
        if (privateKey == null) {
            throw new BusinessException(ErrorCode.EVIDENCE_SEAL_UNAVAILABLE, LocalizedMessage.of(
                    "Aucune clé de cachet n'est configurée (skyrocket.evidence.seal-key) : le dossier de preuve ne peut"
                            + " pas être tenu.",
                    "No seal key is configured (skyrocket.evidence.seal-key): the evidence file cannot be kept."));
        }
        return privateKey;
    }

    /** Régénère la paire depuis les 32 octets de la clé privée et vérifie qu'elle redonne la même clé. */
    private static PublicKey publicKeyOf(EdECPrivateKey key) throws GeneralSecurityException {
        byte[] seed = key.getBytes().orElseThrow(() -> new GeneralSecurityException("Clé privée sans octets"));
        KeyPairGenerator generator = KeyPairGenerator.getInstance(ALGORITHM);
        generator.initialize(NamedParameterSpec.ED25519, new FixedRandom(seed));
        KeyPair pair = generator.generateKeyPair();
        byte[] regenerated = ((EdECPrivateKey) pair.getPrivate()).getBytes().orElseThrow();
        if (!Arrays.equals(seed, regenerated)) {
            throw new GeneralSecurityException("La clé publique ne se déduit pas de la clé privée.");
        }
        return pair.getPublic();
    }

    /** Source « aléatoire » qui rend les octets de la clé privée : seule voie standard vers la clé publique Ed25519. */
    private static final class FixedRandom extends SecureRandom {

        private final byte[] seed;

        FixedRandom(byte[] seed) {
            this.seed = seed.clone();
        }

        @Override
        public void nextBytes(byte[] bytes) {
            System.arraycopy(seed, 0, bytes, 0, Math.min(seed.length, bytes.length));
        }
    }
}
