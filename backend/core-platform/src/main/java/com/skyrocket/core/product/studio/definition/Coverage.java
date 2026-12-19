package com.skyrocket.core.product.studio.definition;

import com.skyrocket.core.product.LocalizedText;
import java.util.List;

/**
 * Garantie : code stable, libellé, nature, obligation légale, rattachements fiscal et réglementaire,
 * plafonds et franchises.
 */
public record Coverage(
        String code,
        LocalizedText name,
        CoverageNature nature,
        boolean mandatoryByLaw,
        String taxCategory,
        String regulatoryCode,
        List<Limit> limits,
        List<Deductible> deductibles) {

    public Coverage {
        limits = List.copyOf(limits);
        deductibles = List.copyOf(deductibles);
    }
}
