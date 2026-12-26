package com.skyrocket.core.docai.policy;

import com.skyrocket.core.docai.DocumentType;
import java.time.Duration;
import java.util.List;
import java.util.Optional;

/**
 * Politique de décision versionnée (§7.6) : produits couverts, question de l'immatriculation et variable de la
 * puissance fiscale dans la saisie du devis, règle de chaque pièce, délai de revue d'une pièce à vérifier (décision
 * n°20 : 72 h par défaut) et part des validations automatiques auditées (§7.8).
 */
public record DecisionPolicy(String code, String version, List<String> products, String plateQuestion,
        String fiscalPowerVariable, List<DocumentRule> documents, Duration reviewDelay, double auditRate) {

    /** Délai de revue par défaut (décision n°20). */
    public static final Duration DEFAULT_REVIEW_DELAY = Duration.ofHours(72);

    public DecisionPolicy {
        products = List.copyOf(products);
        documents = List.copyOf(documents);
        reviewDelay = reviewDelay == null ? DEFAULT_REVIEW_DELAY : reviewDelay;
    }

    public DecisionPolicy(String code, String version, List<String> products, String plateQuestion,
            String fiscalPowerVariable, List<DocumentRule> documents) {
        this(code, version, products, plateQuestion, fiscalPowerVariable, documents, DEFAULT_REVIEW_DELAY, 0);
    }

    public Optional<DocumentRule> rule(DocumentType type) {
        return documents.stream().filter(rule -> rule.type() == type).findFirst();
    }
}
