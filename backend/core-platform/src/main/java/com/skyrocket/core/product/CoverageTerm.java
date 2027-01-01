package com.skyrocket.core.product;

import java.util.List;

/**
 * Garantie d'une version vendue, vue des sinistres (§6.2) : code, nom, nature ({@code CoverageNature}), plafonds et
 * franchises mis en forme en français et en anglais (par exemple « 5 000 000 GNF par sinistre »).
 */
public record CoverageTerm(String code, LocalizedText name, String nature, List<LocalizedText> limits,
        List<LocalizedText> deductibles) {

    public CoverageTerm {
        limits = List.copyOf(limits);
        deductibles = List.copyOf(deductibles);
    }
}
