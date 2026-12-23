package com.skyrocket.core.product.studio.definition;

import java.util.List;

/**
 * Modèle tarifaire d'une version de produit (§4.2, §4.3) : variables tarifaires, tables de décision,
 * étapes de calcul par garantie, jeux de tests, durée du contrat ({@code term}, null : annuel),
 * fractionnements autorisés ({@code instalments}, null : paiement unique) et tests de propriétés. Forme JSON :
 * {@link DefinitionReader} ; compilation et exécution : paquet {@code product.studio.pricing}.
 */
public record PricingModel(
        List<PricingVariable> variables,
        List<DecisionTable> tables,
        List<CoveragePricing> coverages,
        List<PricingTest> tests,
        PricingTerm term,
        InstalmentPlan instalments,
        List<PricingProperty> properties) {

    public PricingModel {
        variables = List.copyOf(variables);
        tables = List.copyOf(tables);
        coverages = List.copyOf(coverages);
        tests = List.copyOf(tests);
        properties = List.copyOf(properties);
    }
}
