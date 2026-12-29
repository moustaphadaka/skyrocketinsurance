package com.skyrocket.core.policy;

import com.skyrocket.core.product.SalePrice.SaleInvoice;
import com.skyrocket.core.product.SalePrice.SaleTax;
import com.skyrocket.kernel.money.RoundingRule;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;

/**
 * Différence de prime d'un avenant (§5.6, §5.8), sans effet : (nouvelle − ancienne quittance annuelle), composante par
 * composante (prime nette, taxes), au prorata des jours restants du terme, chaque composante au franc près, total
 * arrondi selon le pack (décision n°21) avec l'écart sur la ligne d'arrondi. Pas de coût de police d'avenant. Un total
 * positif est une prime complémentaire, un total négatif une ristourne.
 */
public final class EndorsementPremium {

    private EndorsementPremium() {}

    /** Montants signés de la différence. */
    public record Lines(BigDecimal netPremium, BigDecimal taxes, BigDecimal rounding, BigDecimal total) {}

    /**
     * Prorata de {@code effectiveOn} au dernier jour couvert {@code endsOn}, inclus, sur le terme de {@code start} à
     * {@code endsOn}, inclus ; {@code rounding} nul : total sans arrondi.
     */
    public static Lines prorata(SaleInvoice before, SaleInvoice after, LocalDate start, LocalDate endsOn,
            LocalDate effectiveOn, RoundingRule rounding) {
        long remaining = ChronoUnit.DAYS.between(effectiveOn, endsOn) + 1;
        long term = ChronoUnit.DAYS.between(start, endsOn) + 1;
        if (remaining < 1 || remaining > term) {
            throw new IllegalArgumentException("Date d'effet " + effectiveOn + " hors du terme " + start + " – " + endsOn);
        }
        int scale = Math.max(before.netPremium().scale(), after.netPremium().scale());
        BigDecimal net = share(after.netPremium().subtract(before.netPremium()), remaining, term, scale);
        BigDecimal taxes = share(taxes(after).subtract(taxes(before)), remaining, term, scale);
        BigDecimal sum = net.add(taxes);
        BigDecimal total = rounding == null ? sum : rounding.apply(sum).setScale(scale, RoundingMode.UNNECESSARY);
        return new Lines(net, taxes, total.subtract(sum), total);
    }

    private static BigDecimal share(BigDecimal annual, long remaining, long term, int scale) {
        return annual.multiply(BigDecimal.valueOf(remaining)).divide(BigDecimal.valueOf(term), scale, RoundingMode.HALF_UP);
    }

    private static BigDecimal taxes(SaleInvoice invoice) {
        return invoice.taxes().stream().map(SaleTax::amount).reduce(BigDecimal.ZERO, BigDecimal::add);
    }
}
