package com.skyrocket.core.policy;

/**
 * Motifs d'un non-renouvellement (§5.6, résiliation à l'échéance) : demande de l'assuré, ou décision de l'assureur, qui
 * demande le pouvoir de résilier de la délégation.
 */
public enum NonRenewalReason {
    INSURED_REQUEST,
    INSURER_DECISION;

    /** Motif de l'assureur : demande le pouvoir de résilier. */
    public boolean insurer() {
        return this == INSURER_DECISION;
    }
}
