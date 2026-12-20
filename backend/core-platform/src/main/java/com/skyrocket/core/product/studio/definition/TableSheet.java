package com.skyrocket.core.product.studio.definition;

import java.math.BigDecimal;
import java.util.List;

/**
 * Table de décision lue dans un classeur Excel ({@link DecisionTableWorkbook}) : la grille (entrées et lignes)
 * et, si le classeur a sa feuille des propriétés ({@code hasProperties}), le code, la politique de résultat et le
 * résultat par défaut qu'elle porte (nuls quand la cellule est vide).
 */
public record TableSheet(
        String code,
        HitPolicy hitPolicy,
        BigDecimal defaultResult,
        boolean hasProperties,
        List<String> inputs,
        List<TableRow> rows) {

    public TableSheet {
        inputs = List.copyOf(inputs);
        rows = List.copyOf(rows);
    }
}
