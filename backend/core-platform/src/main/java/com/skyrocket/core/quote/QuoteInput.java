package com.skyrocket.core.quote;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import tools.jackson.databind.JsonNode;

/** Saisie d'un devis : client, version de produit, formule, garanties optionnelles, variables, date d'effet. */
public record QuoteInput(
        UUID partyId,
        String productCode,
        String versionNumber,
        String plan,
        List<String> options,
        Map<String, JsonNode> inputs,
        LocalDate effectiveDate) {

    public QuoteInput {
        options = options == null ? List.of() : List.copyOf(options);
        inputs = inputs == null ? Map.of() : Map.copyOf(inputs);
    }
}
