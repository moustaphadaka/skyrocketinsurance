package com.skyrocket.core.product.studio.pricing;

import java.time.LocalDate;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import tools.jackson.databind.JsonNode;

/**
 * Demande de tarification : formule, options demandées, valeur de chaque variable tarifaire et date du pack
 * juridictionnel à appliquer ({@code date} null : la date de référence de la version).
 */
public record PricingRequest(String plan, List<String> options, Map<String, JsonNode> inputs, LocalDate date) {

    public PricingRequest {
        options = options == null ? List.of() : List.copyOf(options);
        inputs = inputs == null ? Map.of() : Collections.unmodifiableMap(new LinkedHashMap<>(inputs));
    }

    public PricingRequest(String plan, List<String> options, Map<String, JsonNode> inputs) {
        this(plan, options, inputs, null);
    }
}
