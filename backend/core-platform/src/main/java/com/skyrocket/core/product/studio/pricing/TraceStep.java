package com.skyrocket.core.product.studio.pricing;

import com.skyrocket.core.product.studio.definition.StepType;
import java.math.BigDecimal;
import java.util.List;

/**
 * Étape de la trace d'une garantie : valeur calculée (6 décimales au plus), table et lignes retenues
 * (indices à partir de 0), facteurs appliqués ; {@code source} {@code JURISDICTION_PACK} pour un plancher lu
 * dans le pack ({@code table} est alors le code de la table du pack).
 */
public record TraceStep(
        int index,
        StepType type,
        String table,
        String into,
        BigDecimal value,
        List<Integer> rows,
        List<String> factors,
        String source) {

    public TraceStep {
        rows = List.copyOf(rows);
        factors = List.copyOf(factors);
    }
}
