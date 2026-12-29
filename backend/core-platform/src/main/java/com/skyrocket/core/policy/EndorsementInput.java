package com.skyrocket.core.policy;

import java.time.LocalDate;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import tools.jackson.databind.JsonNode;

/**
 * Avenant demandé : date d'effet, motif, formule et garanties optionnelles ({@code null} : inchangées), réponses
 * changées par code de question (une réponse vide la retire) et note facultative.
 */
public record EndorsementInput(LocalDate effectiveOn, EndorsementReason reason, String plan, List<String> options,
        Map<String, JsonNode> answers, String note) {

    public EndorsementInput {
        options = options == null ? null : List.copyOf(options);
        answers = answers == null ? Map.of() : Collections.unmodifiableMap(new LinkedHashMap<>(answers));
    }
}
