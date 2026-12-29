package com.skyrocket.core.policy;

/**
 * Motifs de suspension (§5.6) : véhicule immobilisé, à la demande de l'assuré ; prime impayée, à l'initiative de
 * l'assureur (pouvoir de résiliation de la délégation exigé).
 */
public enum SuspensionReason {
    VEHICLE_IMMOBILISED(false),
    UNPAID_PREMIUM(true);

    private final boolean insurerInitiated;

    SuspensionReason(boolean insurerInitiated) {
        this.insurerInitiated = insurerInitiated;
    }

    /** Suspension à l'initiative de l'assureur. */
    public boolean insurerInitiated() {
        return insurerInitiated;
    }
}
