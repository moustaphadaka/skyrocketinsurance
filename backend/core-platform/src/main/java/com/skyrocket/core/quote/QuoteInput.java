package com.skyrocket.core.quote;

import java.time.Instant;
import java.time.LocalDate;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import tools.jackson.databind.JsonNode;

/**
 * Saisie d'un devis : client, version de produit, formule, garanties optionnelles, variables (version sans
 * questionnaire) ou réponses au questionnaire, date d'effet. Une réponse JSON null est une question sans réponse.
 * {@code capturedOfflineAt} : heure d'enregistrement du brouillon sur l'appareil, pour une saisie faite hors ligne.
 */
public record QuoteInput(
        UUID partyId,
        String productCode,
        String versionNumber,
        String plan,
        List<String> options,
        Map<String, JsonNode> inputs,
        Map<String, JsonNode> answers,
        LocalDate effectiveDate,
        Instant capturedOfflineAt) {

    public QuoteInput {
        options = options == null ? List.of() : List.copyOf(options);
        inputs = inputs == null ? Map.of() : Map.copyOf(inputs);
        answers = answers == null ? Map.of() : Collections.unmodifiableMap(new LinkedHashMap<>(answers));
    }

    /** Saisie en ligne. */
    public QuoteInput(
            UUID partyId,
            String productCode,
            String versionNumber,
            String plan,
            List<String> options,
            Map<String, JsonNode> inputs,
            Map<String, JsonNode> answers,
            LocalDate effectiveDate) {
        this(partyId, productCode, versionNumber, plan, options, inputs, answers, effectiveDate, null);
    }

    /** Saisie par variables, sans réponses. */
    public QuoteInput(
            UUID partyId,
            String productCode,
            String versionNumber,
            String plan,
            List<String> options,
            Map<String, JsonNode> inputs,
            LocalDate effectiveDate) {
        this(partyId, productCode, versionNumber, plan, options, inputs, Map.of(), effectiveDate);
    }
}
