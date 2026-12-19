package com.skyrocket.core.product.studio.definition;

import java.math.BigDecimal;
import java.util.List;

/**
 * Étape de calcul ; les champs utiles dépendent du type : {@code TABLE} ({@code table}, {@code into}),
 * {@code FORMULA} ({@code expression}, {@code into}), {@code COEFFICIENTS} ({@code factors}),
 * {@code FLOOR} ({@code minimum}).
 */
public record PricingStep(
        StepType type, String table, String into, String expression, List<Factor> factors, BigDecimal minimum) {

    public PricingStep {
        factors = List.copyOf(factors);
    }
}
