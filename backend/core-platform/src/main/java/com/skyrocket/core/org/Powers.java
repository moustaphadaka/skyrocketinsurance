package com.skyrocket.core.org;

import java.math.BigDecimal;
import java.util.HashSet;
import java.util.Set;

/**
 * Pouvoirs d'une délégation (§3.5) : produits couverts, plafonds et droits. Un plafond {@code null} vaut « sans
 * limite ».
 *
 * @param products codes des produits que le titulaire peut traiter
 * @param maxSumInsured capital assuré maximal
 * @param maxDiscountPercent remise commerciale maximale, en pour cent
 * @param referralLevel niveau d'arbitrage des renvois, de 0 (aucun) à 3
 * @param canIssue droit d'émettre une police
 * @param canCancel droit de résilier une police
 * @param maxClaimPayment règlement de sinistre maximal
 */
public record Powers(
        Set<String> products,
        BigDecimal maxSumInsured,
        BigDecimal maxDiscountPercent,
        int referralLevel,
        boolean canIssue,
        boolean canCancel,
        BigDecimal maxClaimPayment) {

    public Powers {
        products = Set.copyOf(products);
    }

    /** Pouvoirs combinés au plus restrictif : intersection des produits, minimum des plafonds, « et » des droits. */
    public Powers restrict(Powers other) {
        Set<String> common = new HashSet<>(products);
        common.retainAll(other.products);
        return new Powers(
                common,
                min(maxSumInsured, other.maxSumInsured),
                min(maxDiscountPercent, other.maxDiscountPercent),
                Math.min(referralLevel, other.referralLevel),
                canIssue && other.canIssue,
                canCancel && other.canCancel,
                min(maxClaimPayment, other.maxClaimPayment));
    }

    private static BigDecimal min(BigDecimal a, BigDecimal b) {
        if (a == null) {
            return b;
        }
        if (b == null) {
            return a;
        }
        return a.compareTo(b) <= 0 ? a : b;
    }
}
