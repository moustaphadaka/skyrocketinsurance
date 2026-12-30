package com.skyrocket.core.policy;

/**
 * État d'une proposition de renouvellement (§5.7) : proposée (ouverte), acceptée (le contrat est renouvelé), refusée
 * (non-renouvellement), expirée (contrat temporaire impayé à l'échéance) ou retirée (revue, ou remplacée par un acte de
 * gestion sur le risque courant).
 */
public enum RenewalState {
    PROPOSED,
    ACCEPTED,
    DECLINED,
    LAPSED,
    WITHDRAWN
}
