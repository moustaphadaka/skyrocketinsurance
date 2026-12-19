package com.skyrocket.core.product.studio.definition;

import com.skyrocket.core.product.LocalizedText;
import java.math.BigDecimal;
import java.util.List;

/**
 * Variable tarifaire, fournie à chaque tarification : liste de valeurs admises (texte) ou bornes
 * (nombre), facultatives.
 */
public record PricingVariable(
        String code, LocalizedText label, VariableType type, List<String> values, BigDecimal minimum, BigDecimal maximum) {

    public PricingVariable {
        values = List.copyOf(values);
    }
}
