package com.skyrocket.core.product.studio.definition;

import com.skyrocket.core.product.LocalizedText;
import java.util.List;

/**
 * Définition d'une version de produit (§4.2) : nom, description facultative, garanties, formules qui les
 * assemblent, modèle tarifaire ({@code pricing}, null tant qu'il n'est pas saisi) et questionnaire
 * ({@code questionnaire}, null sans questionnaire : la vente demande alors chaque variable tarifaire). Forme JSON :
 * {@link DefinitionReader}.
 */
public record ProductDefinition(
        LocalizedText name,
        LocalizedText description,
        List<Coverage> coverages,
        List<Plan> plans,
        PricingModel pricing,
        Questionnaire questionnaire) {

    public ProductDefinition {
        coverages = List.copyOf(coverages);
        plans = List.copyOf(plans);
    }

    /** Définition sans questionnaire. */
    public ProductDefinition(
            LocalizedText name,
            LocalizedText description,
            List<Coverage> coverages,
            List<Plan> plans,
            PricingModel pricing) {
        this(name, description, coverages, plans, pricing, null);
    }
}
