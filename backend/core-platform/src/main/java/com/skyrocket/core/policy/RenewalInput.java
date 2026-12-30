package com.skyrocket.core.policy;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import tools.jackson.databind.JsonNode;

/**
 * Conditions revues d'un renouvellement (§5.7) : réponses changées par code de question (variables tarifaires pour un
 * produit sans questionnaire), vide pour un renouvellement à l'identique ; note facultative.
 */
public record RenewalInput(Map<String, JsonNode> answers, String note) {

    public RenewalInput {
        answers = answers == null ? Map.of() : Collections.unmodifiableMap(new LinkedHashMap<>(answers));
    }
}
