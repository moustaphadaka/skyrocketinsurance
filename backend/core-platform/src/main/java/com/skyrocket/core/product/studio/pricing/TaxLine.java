package com.skyrocket.core.product.studio.pricing;

import java.math.BigDecimal;
import java.util.Map;

/** Ligne de taxe d'une quittance : taux du pack, assiette et montant arrondi à la précision de la devise. */
public record TaxLine(String code, Map<String, String> label, BigDecimal rate, BigDecimal base, BigDecimal amount) {

    public TaxLine {
        label = Map.copyOf(label);
    }
}
