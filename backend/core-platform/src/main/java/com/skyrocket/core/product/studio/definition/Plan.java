package com.skyrocket.core.product.studio.definition;

import com.skyrocket.core.product.LocalizedText;
import java.util.List;

/** Formule : assemblage de garanties incluses ou optionnelles (Tiers, Tiers Plus, Tous Risques…). */
public record Plan(String code, LocalizedText name, List<PlanCoverage> coverages) {

    public Plan {
        coverages = List.copyOf(coverages);
    }
}
