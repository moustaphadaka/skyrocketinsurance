package com.skyrocket.core.product.studio.definition;

import java.math.BigDecimal;
import java.util.List;
import java.util.Set;

/**
 * Fractionnements autorisés (§4.2, §4.3) : la variable textuelle {@code variable} choisit une option, qui
 * donne la période entre deux échéances ({@code months}) et la majoration de la prime, en pourcentage
 * ({@code loading}, de 0 à 100).
 */
public record InstalmentPlan(String variable, List<Option> options) {

    /** Périodes admises, en mois : elles divisent une année. */
    public static final Set<Integer> PERIODS = Set.of(1, 2, 3, 4, 6, 12);

    /** Nombre d'options au plus. */
    public static final int MAX_OPTIONS = 6;

    public InstalmentPlan {
        options = List.copyOf(options);
    }

    /** Option de fractionnement : valeur de la variable, période en mois et majoration en pourcentage. */
    public record Option(String value, int months, BigDecimal loading) {}
}
