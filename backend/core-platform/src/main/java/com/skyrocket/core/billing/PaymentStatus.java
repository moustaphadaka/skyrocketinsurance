package com.skyrocket.core.billing;

/**
 * État d'une demande de paiement. {@code CREATED} : enregistrée, pas encore transmise à l'opérateur ;
 * {@code PENDING} : le payeur a reçu la demande sur son téléphone ; {@code CONFIRMED} : l'opérateur a confirmé le
 * paiement ; {@code FAILED} : refusée par l'opérateur ou passerelle indisponible ; {@code EXPIRED} : échue sans
 * réponse ; {@code CANCELLED} : annulée par l'agent. Une demande en attente dont l'échéance est passée se lit
 * {@code EXPIRED} avant même d'être réécrite.
 */
public enum PaymentStatus {
    CREATED,
    PENDING,
    CONFIRMED,
    FAILED,
    EXPIRED,
    CANCELLED;

    /** Demande encore active : une seule par objet. */
    public boolean open() {
        return this == CREATED || this == PENDING;
    }
}
