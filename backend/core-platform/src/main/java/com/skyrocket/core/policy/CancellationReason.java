package com.skyrocket.core.policy;

/**
 * Motifs normalisés de résiliation (§5.6). Ceux de l'assureur (non-paiement, après sinistre, aggravation refusée)
 * exigent le pouvoir de résiliation de la délégation (§3.5) et, pour le non-paiement, ne donnent pas de ristourne.
 */
public enum CancellationReason {
    INSURED_REQUEST(false),
    VEHICLE_SOLD(false),
    DEATH(false),
    NON_PAYMENT(true),
    AFTER_CLAIM(true),
    AGGRAVATION_REFUSED(true);

    private final boolean insurerInitiated;

    CancellationReason(boolean insurerInitiated) {
        this.insurerInitiated = insurerInitiated;
    }

    /** Résiliation à l'initiative de l'assureur. */
    public boolean insurerInitiated() {
        return insurerInitiated;
    }

    /** Une ristourne est due pour la période non courue. */
    public boolean refundable() {
        return this != NON_PAYMENT;
    }
}
