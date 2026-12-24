package com.skyrocket.core.evidence;

/**
 * Intégrité d'un dossier relu : vérifiée, ou rompue à la première étape fautive avec sa raison ({@code HASH_MISMATCH}
 * empreinte ou chaînage faux, {@code SEAL_INVALID} cachet faux, {@code UNKNOWN_KEY} cachet d'une autre clé,
 * {@code SEQUENCE_GAP} étape manquante).
 */
public record EvidenceIntegrity(boolean verified, Integer brokenAt, String reason) {

    static final EvidenceIntegrity VERIFIED = new EvidenceIntegrity(true, null, null);

    static EvidenceIntegrity brokenAt(int sequence, String reason) {
        return new EvidenceIntegrity(false, sequence, reason);
    }
}
