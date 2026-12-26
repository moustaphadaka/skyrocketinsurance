package com.skyrocket.core.attestation;

/** État d'une attestation à un instant donné : seul ce qu'affiche la vérification publique. */
public enum AttestationStatus {
    /** Dans sa période de garantie, non annulée. */
    VALID,
    /** Garantie pas encore commencée (prise d'effet future). */
    NOT_YET_VALID,
    /** Dernier jour couvert passé. */
    EXPIRED,
    /** Annulée par l'administrateur ; prime sur la période. */
    REVOKED
}
