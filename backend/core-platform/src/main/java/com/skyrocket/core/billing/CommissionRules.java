package com.skyrocket.core.billing;

import com.skyrocket.core.product.CommissionSchedule;
import com.skyrocket.core.product.SalePrice.SaleCoverage;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.List;
import java.util.Optional;
import java.util.function.Function;

/**
 * Calcul des commissions (§5.8, Java pur) : taux effectif d'un canal pour une vente, pondéré par les primes nettes de
 * ses garanties et ramené au plafond du pack de chaque catégorie fiscale (R8), puis montant d'une commission à la
 * précision de la devise.
 */
public final class CommissionRules {

    /** Échelle des taux effectifs, en pour cent. */
    public static final int RATE_SCALE = 4;

    private static final BigDecimal HUNDRED = BigDecimal.valueOf(100);

    private CommissionRules() {}

    /**
     * Taux effectif du canal, en pour cent à quatre décimales : somme des primes de chaque garantie multipliées par son
     * taux (plafonné par la catégorie fiscale de la garantie), divisée par la prime totale. Une garantie absente du
     * barème, ou sans taux pour le canal, compte pour zéro ; des primes nulles donnent zéro.
     */
    public static BigDecimal effectiveRate(List<SaleCoverage> coverages, CommissionSchedule schedule, String channel,
            Function<String, Optional<BigDecimal>> capOfCategory) {
        BigDecimal total = BigDecimal.ZERO;
        BigDecimal weighted = BigDecimal.ZERO;
        for (SaleCoverage coverage : coverages) {
            total = total.add(coverage.premium());
            weighted = weighted.add(coverage.premium().multiply(rate(schedule, coverage.code(), channel, capOfCategory)));
        }
        if (total.signum() == 0) {
            return BigDecimal.ZERO.setScale(RATE_SCALE);
        }
        return weighted.divide(total, RATE_SCALE, RoundingMode.HALF_UP);
    }

    /** Commission d'une assiette au taux donné (en pour cent), arrondie au demi supérieur à {@code scale} décimales. */
    public static BigDecimal amount(BigDecimal base, BigDecimal rate, int scale) {
        return base.multiply(rate).divide(HUNDRED, scale, RoundingMode.HALF_UP);
    }

    private static BigDecimal rate(CommissionSchedule schedule, String coverage, String channel,
            Function<String, Optional<BigDecimal>> capOfCategory) {
        return schedule.coverages().stream()
                .filter(item -> item.coverage().equals(coverage))
                .findFirst()
                .map(item -> {
                    BigDecimal rate = item.rates().getOrDefault(channel, BigDecimal.ZERO);
                    Optional<BigDecimal> cap = item.taxCategory() == null
                            ? Optional.empty()
                            : capOfCategory.apply(item.taxCategory());
                    return cap.filter(max -> rate.compareTo(max) > 0).orElse(rate);
                })
                .orElse(BigDecimal.ZERO);
    }
}
