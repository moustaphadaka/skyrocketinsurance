package com.skyrocket.core.product.studio.definition;

import java.util.List;

/** Composant tarifaire d'une garantie : étapes exécutées dans l'ordre ; la prime est {@code premium}. */
public record CoveragePricing(String coverage, List<PricingStep> steps) {

    public CoveragePricing {
        steps = List.copyOf(steps);
    }
}
