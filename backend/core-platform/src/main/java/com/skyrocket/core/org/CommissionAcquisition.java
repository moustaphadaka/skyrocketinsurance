package com.skyrocket.core.org;

/**
 * Moment où une commission est acquise (§5.8) : à l'émission du contrat, ou à l'encaissement de la quittance qui la
 * porte (règle par défaut d'une organisation sans délégation ou sans règle).
 */
public enum CommissionAcquisition {
    ISSUANCE,
    COLLECTION
}
