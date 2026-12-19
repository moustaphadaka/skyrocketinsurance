package com.skyrocket.core.product.studio.pricing;

import java.math.BigDecimal;
import java.util.List;

/**
 * Quittance (§4.5 n°5) : prime nette, coût de police ({@code policyFee}, null si le pack n'a pas de barème
 * pour la branche), taxes, arrondi du total ({@code rounding}, signé, hors assiette des taxes) et prime TTC.
 */
public record Invoice(
        BigDecimal netPremium, BigDecimal policyFee, List<TaxLine> taxes, BigDecimal rounding, BigDecimal total) {

    public Invoice {
        taxes = List.copyOf(taxes);
    }
}
