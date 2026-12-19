package com.skyrocket.core.product.studio.pricing;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import tools.jackson.databind.JsonNode;

/** Demande de tarification : formule, options demandées et valeur de chaque variable tarifaire. */
public record PricingRequest(String plan, List<String> options, Map<String, JsonNode> inputs) {

    public PricingRequest {
        options = options == null ? List.of() : List.copyOf(options);
        inputs = inputs == null ? Map.of() : Collections.unmodifiableMap(new LinkedHashMap<>(inputs));
    }
}
