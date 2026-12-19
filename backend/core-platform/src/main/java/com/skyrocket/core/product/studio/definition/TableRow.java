package com.skyrocket.core.product.studio.definition;

import java.math.BigDecimal;
import java.util.List;

/** Ligne d'une table de décision : une cellule de condition par entrée, dans l'ordre des entrées. */
public record TableRow(List<String> when, BigDecimal result) {

    public TableRow {
        when = List.copyOf(when);
    }
}
