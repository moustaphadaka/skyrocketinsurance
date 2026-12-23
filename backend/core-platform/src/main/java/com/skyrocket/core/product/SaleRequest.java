package com.skyrocket.core.product;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import tools.jackson.databind.JsonNode;

/** Demande de tarification de vente : formule, garanties optionnelles, saisie des variables, date d'effet. */
public record SaleRequest(String plan, List<String> options, Map<String, JsonNode> inputs, LocalDate effectiveDate) {

    public SaleRequest {
        options = options == null ? List.of() : List.copyOf(options);
        inputs = inputs == null ? Map.of() : Map.copyOf(inputs);
    }
}
