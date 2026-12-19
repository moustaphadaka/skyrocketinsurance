package com.skyrocket.kernel.money;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Objects;

/**
 * Règle d'arrondi à un incrément (par exemple la centaine), définie par le pack juridictionnel.
 *
 * @param increment pas d'arrondi, strictement positif
 * @param mode mode d'arrondi appliqué au nombre d'incréments
 */
public record RoundingRule(BigDecimal increment, RoundingMode mode) {

    /**
     * Guinée : total de chaque quittance arrondi à la centaine (décision n°21). Le mode « au plus
     * proche » reste à confirmer par la Direction Juridique (§17.2, point 6).
     */
    public static final RoundingRule GNF_INVOICE_TOTAL = new RoundingRule(new BigDecimal("100"), RoundingMode.HALF_UP);

    public RoundingRule {
        Objects.requireNonNull(increment, "increment");
        Objects.requireNonNull(mode, "mode");
        if (increment.signum() <= 0) {
            throw new IllegalArgumentException("L'incrément d'arrondi doit être strictement positif : " + increment);
        }
    }

    /** Arrondit la valeur au multiple de l'incrément le plus proche selon le mode. */
    public BigDecimal apply(BigDecimal value) {
        BigDecimal steps = value.divide(increment, 0, mode);
        return steps.multiply(increment).stripTrailingZeros();
    }
}
