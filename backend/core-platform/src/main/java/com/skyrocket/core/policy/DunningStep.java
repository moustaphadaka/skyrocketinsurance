package com.skyrocket.core.policy;

/** Étape de la procédure de non-paiement due à une date : aucune, mise en demeure, suspension ou résiliation. */
public enum DunningStep {
    NONE,
    FORMAL_NOTICE,
    SUSPENSION,
    CANCELLATION
}
