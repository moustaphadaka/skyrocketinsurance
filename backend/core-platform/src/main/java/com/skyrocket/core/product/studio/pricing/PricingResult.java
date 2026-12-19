package com.skyrocket.core.product.studio.pricing;

import com.skyrocket.kernel.money.CurrencyCode;
import java.math.BigDecimal;
import java.util.List;

/** Résultat d'une tarification : primes par garantie, dans l'ordre de la formule, et total. */
public record PricingResult(CurrencyCode currency, String plan, List<CoveragePremium> coverages, BigDecimal total) {

    public PricingResult {
        coverages = List.copyOf(coverages);
    }
}
