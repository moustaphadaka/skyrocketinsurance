package com.skyrocket.core.product.studio.definition;

import com.skyrocket.core.product.LocalizedText;
import java.util.List;

/**
 * Garantie : code stable, libellé, nature, obligation légale, rattachements fiscal et réglementaire,
 * plafonds, franchises et barème de commission par canal (liste vide sans barème).
 */
public record Coverage(
        String code,
        LocalizedText name,
        CoverageNature nature,
        boolean mandatoryByLaw,
        String taxCategory,
        String regulatoryCode,
        List<Limit> limits,
        List<Deductible> deductibles,
        List<CommissionRate> commissions) {

    public Coverage {
        limits = List.copyOf(limits);
        deductibles = List.copyOf(deductibles);
        commissions = commissions == null ? List.of() : List.copyOf(commissions);
    }
}
