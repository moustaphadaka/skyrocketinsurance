package com.skyrocket.core.product.studio.definition;

import com.skyrocket.core.product.LocalizedText;
import java.math.BigDecimal;
import java.util.List;

/**
 * Table de décision (§4.3) : une colonne par variable d'entrée, une cellule de condition par entrée et par
 * ligne, un résultat numérique ; {@code defaultResult} (JSON {@code default}) s'applique quand aucune
 * ligne ne convient.
 */
public record DecisionTable(
        String code,
        LocalizedText label,
        HitPolicy hitPolicy,
        List<String> inputs,
        List<TableRow> rows,
        BigDecimal defaultResult) {

    public DecisionTable {
        inputs = List.copyOf(inputs);
        rows = List.copyOf(rows);
    }
}
