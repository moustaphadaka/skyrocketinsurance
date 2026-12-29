package com.skyrocket.core.policy;

/**
 * Mode de renouvellement d'un contrat (§5.7) : tacite reconduction (contrat annuel, renouvelé à l'échéance même
 * impayé) ou temporaire (court terme : seul le paiement du nouveau terme crée la nouvelle période).
 */
public enum RenewalMode {
    TACIT,
    TEMPORARY
}
