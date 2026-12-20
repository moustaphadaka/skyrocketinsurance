package com.skyrocket.core.product.studio.pricing;

import com.skyrocket.core.product.studio.definition.StepType;
import java.math.BigDecimal;
import java.util.List;

/**
 * Étape de la trace d'une garantie : valeur calculée (6 décimales au plus), table et lignes retenues
 * (indices à partir de 0), facteurs appliqués ; {@code source} {@code JURISDICTION_PACK} pour un plancher lu
 * dans le pack ({@code table} est alors le code de la table du pack), {@value #PRORATA} pour une durée sans
 * table. {@code coefficient} (6 décimales au plus) est le multiplicateur d'une remise ou majoration
 * ({@code ADJUSTMENT}, la variable dans {@code factors}), d'une durée ({@code DURATION}) ou du fractionnement
 * ({@code INSTALMENT}, l'option dans {@code factors}) ; null pour les autres étapes.
 */
public record TraceStep(
        int index,
        StepType type,
        String table,
        String into,
        BigDecimal value,
        List<Integer> rows,
        List<String> factors,
        String source,
        BigDecimal coefficient) {

    /** Source d'une durée sans table de court terme : prime × durée / 12. */
    public static final String PRORATA = "PRORATA";

    public TraceStep {
        rows = List.copyOf(rows);
        factors = List.copyOf(factors);
    }
}
