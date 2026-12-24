package com.skyrocket.core.product.studio.definition;

import java.math.BigDecimal;
import java.util.List;
import tools.jackson.databind.JsonNode;

/**
 * Condition d'affichage : la question {@code question}, posée avant, a pour réponse l'une des {@code values} (oui ou
 * non, option, texte), ou une réponse numérique entre {@code minimum} et {@code maximum} (bornes incluses,
 * facultatives). {@code values} est null quand la condition porte sur des bornes.
 */
public record QuestionCondition(String question, List<JsonNode> values, BigDecimal minimum, BigDecimal maximum) {

    public QuestionCondition {
        values = values == null ? null : List.copyOf(values);
    }
}
