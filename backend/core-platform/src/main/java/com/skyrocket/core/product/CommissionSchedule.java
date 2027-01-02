package com.skyrocket.core.product;

import java.math.BigDecimal;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Barème de commission d'une version publiée (§4, rubrique « Distribution ») : pour chaque garantie, sa catégorie
 * fiscale (qui désigne le plafond du pack) et ses taux par canal, en pour cent de la prime nette.
 */
public record CommissionSchedule(List<CoverageCommission> coverages) {

    public CommissionSchedule {
        coverages = List.copyOf(coverages);
    }

    /** Taux de la garantie pour le canal ; 0 si la garantie ou le canal ne figure pas au barème. */
    public BigDecimal rate(String coverage, String channel) {
        return coverages.stream()
                .filter(item -> item.coverage().equals(coverage))
                .findFirst()
                .map(item -> item.rates().getOrDefault(channel, BigDecimal.ZERO))
                .orElse(BigDecimal.ZERO);
    }

    /** Taux d'une garantie par canal (clé : nom du canal, dans l'ordre du barème). */
    public record CoverageCommission(String coverage, String taxCategory, Map<String, BigDecimal> rates) {
        public CoverageCommission {
            rates = Collections.unmodifiableMap(new LinkedHashMap<>(rates));
        }
    }
}
