package com.skyrocket.core.policy;

/**
 * Motif d'un avenant tarifé (§5.6) : changement de véhicule, de la déclaration du risque (usage, zone, conducteur,
 * antivol…), de formule ou de garanties optionnelles.
 */
public enum EndorsementReason {
    VEHICLE_CHANGE,
    RISK_CHANGE,
    PLAN_CHANGE,
    COVERAGE_CHANGE
}
