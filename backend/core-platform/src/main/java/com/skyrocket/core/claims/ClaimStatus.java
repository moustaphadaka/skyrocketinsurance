package com.skyrocket.core.claims;

/**
 * État d'un sinistre (§6.3) : déclaré (passage, le temps de la vérification), garantie à vérifier par un gestionnaire,
 * dossier ouvert ou prise en charge refusée.
 */
public enum ClaimStatus {
    DECLARED,
    COVERAGE_REVIEW,
    OPEN,
    REJECTED
}
