package com.skyrocket.core.product.studio.definition;

/**
 * Types d'étape de calcul (§4.3). {@code INSTALMENT} n'apparaît que dans la trace : la majoration de
 * fractionnement vient du réglage {@link InstalmentPlan} du modèle, pas d'une étape de la définition.
 */
public enum StepType {
    TABLE,
    FORMULA,
    COEFFICIENTS,
    FLOOR,
    ADJUSTMENT,
    DURATION,
    INSTALMENT
}
