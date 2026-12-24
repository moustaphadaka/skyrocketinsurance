package com.skyrocket.core.product.studio.definition;

import com.skyrocket.core.product.LocalizedText;
import java.math.BigDecimal;
import java.util.List;

/**
 * Test de propriété (§4.3) : le jeu de test {@code test} est tarifé pour chaque valeur de {@code values}, dans
 * l'ordre croissant, la variable numérique {@code variable} remplacée ; la prime de {@code target} ({@code TOTAL}
 * ou le code d'une garantie) doit évoluer dans le sens {@code direction}. Exemple : la prime ne diminue pas quand
 * la valeur assurée augmente.
 */
public record PricingProperty(
        String code,
        LocalizedText label,
        String test,
        String variable,
        List<BigDecimal> values,
        String target,
        PropertyDirection direction) {

    /** Cible de la prime totale. */
    public static final String TOTAL = "TOTAL";

    public PricingProperty {
        values = List.copyOf(values);
    }
}
