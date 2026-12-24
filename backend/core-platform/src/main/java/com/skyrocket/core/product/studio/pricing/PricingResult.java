package com.skyrocket.core.product.studio.pricing;

import com.skyrocket.core.referential.JurisdictionPack;
import com.skyrocket.kernel.money.CurrencyCode;
import java.math.BigDecimal;
import java.util.List;

/**
 * Résultat d'une tarification : primes par garantie, dans l'ordre de la formule, et total (prime nette) ;
 * pack juridictionnel en vigueur et quittance (nuls sans pack, quittance nulle si le pack est dans une autre
 * devise que le produit) ; durée du contrat en mois, échéancier de la quittance (vide sans quittance) et règles de
 * souscription déclenchées, dans l'ordre de la définition.
 */
public record PricingResult(
        CurrencyCode currency,
        String plan,
        List<CoveragePremium> coverages,
        BigDecimal total,
        JurisdictionPack pack,
        Invoice invoice,
        int termMonths,
        List<Instalment> schedule,
        List<RuleOutcome> rules) {

    public PricingResult {
        coverages = List.copyOf(coverages);
        schedule = List.copyOf(schedule);
        rules = rules == null ? List.of() : List.copyOf(rules);
    }

    /** Résultat sans règle déclenchée. */
    public PricingResult(
            CurrencyCode currency,
            String plan,
            List<CoveragePremium> coverages,
            BigDecimal total,
            JurisdictionPack pack,
            Invoice invoice,
            int termMonths,
            List<Instalment> schedule) {
        this(currency, plan, coverages, total, pack, invoice, termMonths, schedule, List.of());
    }
}
