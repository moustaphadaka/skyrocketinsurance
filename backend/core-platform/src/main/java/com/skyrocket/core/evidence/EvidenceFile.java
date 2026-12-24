package com.skyrocket.core.evidence;

import java.util.List;
import java.util.UUID;

/** Dossier de preuve d'un objet : étapes dans l'ordre, intégrité recalculée et clé publique du cachet. */
public record EvidenceFile(
        String subjectType, UUID subjectId, List<EvidenceStep> steps, EvidenceIntegrity integrity, SealKey seal) {

    public EvidenceFile {
        steps = List.copyOf(steps);
    }

    /** Clé publique du cachet : algorithme, identifiant et clé X.509 (DER) en base64. */
    public record SealKey(String algorithm, String keyId, String publicKey) {}
}
