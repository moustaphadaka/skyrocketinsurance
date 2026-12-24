package com.skyrocket.core.org;

/** Rôle d'une entité légale dans la distribution (§3.3). */
public enum EntityRole {
    /** Distribue pour un porteur, dans les limites d'une convention de délégation. */
    DISTRIBUTOR,
    /** Porte le risque et délègue sa distribution. */
    CARRIER,
    /** Assureur qui porte et distribue lui-même : ses utilisateurs ne sont bornés par aucune convention. */
    INSURER
}
