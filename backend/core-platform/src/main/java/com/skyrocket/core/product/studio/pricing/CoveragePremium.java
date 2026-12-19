package com.skyrocket.core.product.studio.pricing;

import java.math.BigDecimal;
import java.util.List;

/** Prime nette d'une garantie, arrondie à la précision de la devise, et sa trace. */
public record CoveragePremium(String coverage, BigDecimal premium, List<TraceStep> trace) {

    public CoveragePremium {
        trace = List.copyOf(trace);
    }
}
