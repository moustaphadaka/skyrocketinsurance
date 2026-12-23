package com.skyrocket.core.party;

/**
 * Niveau de connaissance du client, calculé et jamais saisi : {@code NONE} (nom seul), {@code BASIC} (nom et
 * téléphone), {@code IDENTIFIED} (plus une pièce d'identité en cours de validité), {@code VERIFIED} (pièce validée,
 * à venir avec la validation des pièces).
 */
public enum KycLevel {
    NONE,
    BASIC,
    IDENTIFIED,
    VERIFIED
}
