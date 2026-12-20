package com.skyrocket.core.product.studio.definition;

import java.math.BigDecimal;
import java.util.List;

/**
 * Étape de calcul ; les champs utiles dépendent du type : {@code TABLE} ({@code table}, {@code into}),
 * {@code FORMULA} ({@code expression}, {@code into}), {@code COEFFICIENTS} ({@code factors}),
 * {@code FLOOR} ({@code minimum}, ou {@code source} {@value #JURISDICTION_PACK} : le tarif minimum RC du
 * pack juridictionnel en vigueur), {@code ADJUSTMENT} ({@code variable} : remise ou majoration en pourcentage,
 * bornée par la variable), {@code DURATION} ({@code table} de coefficients de court terme, ou prorata sans
 * table).
 */
public record PricingStep(
        StepType type,
        String table,
        String into,
        String expression,
        List<Factor> factors,
        BigDecimal minimum,
        String source,
        String variable) {

    /** Seule source de plancher : le tarif minimum RC du pack juridictionnel. */
    public static final String JURISDICTION_PACK = "JURISDICTION_PACK";

    public PricingStep {
        factors = List.copyOf(factors);
    }
}
