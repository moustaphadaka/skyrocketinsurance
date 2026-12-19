package com.skyrocket.core.product.studio.definition;

import com.skyrocket.core.product.LocalizedText;
import java.util.List;

/**
 * Définition d'une version de produit (§4.2) : nom, description facultative, garanties, formules qui les
 * assemblent et modèle tarifaire ({@code pricing}, null tant qu'il n'est pas saisi). Forme JSON :
 * {@link DefinitionReader}.
 */
public record ProductDefinition(
        LocalizedText name,
        LocalizedText description,
        List<Coverage> coverages,
        List<Plan> plans,
        PricingModel pricing) {

    public ProductDefinition {
        coverages = List.copyOf(coverages);
        plans = List.copyOf(plans);
    }
}
