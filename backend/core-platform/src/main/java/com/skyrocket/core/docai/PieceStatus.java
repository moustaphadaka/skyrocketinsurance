package com.skyrocket.core.docai;

/**
 * État d'une pièce : en attente de lecture, validée, refusée (avec consigne de reprise), à vérifier par un agent, ou
 * remplacée par une pièce plus récente du même type.
 */
public enum PieceStatus {
    PENDING,
    VALIDATED,
    REJECTED,
    TO_REVIEW,
    SUPERSEDED;

    /** Vrai pour une décision (validée, refusée, à vérifier). */
    public boolean decided() {
        return this == VALIDATED || this == REJECTED || this == TO_REVIEW;
    }
}
