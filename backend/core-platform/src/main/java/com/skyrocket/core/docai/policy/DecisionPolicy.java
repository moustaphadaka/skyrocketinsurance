package com.skyrocket.core.docai.policy;

import com.skyrocket.core.docai.DocumentType;
import java.util.List;
import java.util.Optional;

/**
 * Politique de décision versionnée (§7.6) : produits couverts, question de l'immatriculation et variable de la
 * puissance fiscale dans la saisie du devis, règle de chaque pièce.
 */
public record DecisionPolicy(String code, String version, List<String> products, String plateQuestion,
        String fiscalPowerVariable, List<DocumentRule> documents) {

    public DecisionPolicy {
        products = List.copyOf(products);
        documents = List.copyOf(documents);
    }

    public Optional<DocumentRule> rule(DocumentType type) {
        return documents.stream().filter(rule -> rule.type() == type).findFirst();
    }
}
