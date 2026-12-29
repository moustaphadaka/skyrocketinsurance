package com.skyrocket.gateway.tool;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Schémas JSON des entrées d'outil. */
final class Schemas {

    private Schemas() {}

    static Map<String, Object> object(Map<String, Object> properties, List<String> required) {
        Map<String, Object> schema = new LinkedHashMap<>();
        schema.put("type", "object");
        schema.put("properties", new LinkedHashMap<>(properties));
        schema.put("required", required);
        schema.put("additionalProperties", false);
        return schema;
    }

    static Map<String, Object> string(String description) {
        return Map.of("type", "string", "description", description);
    }

    static Map<String, Object> integer(String description, int minimum, int maximum) {
        return Map.of("type", "integer", "description", description, "minimum", minimum, "maximum", maximum);
    }

    static Map<String, Object> bool(String description) {
        return Map.of("type", "boolean", "description", description);
    }

    static Map<String, Object> enumeration(String description, List<String> values) {
        return Map.of("type", "string", "description", description, "enum", values);
    }

    static Map<String, Object> free(String description) {
        return Map.of("type", "object", "description", description, "additionalProperties", true);
    }

    static Map<String, Object> strings(String description) {
        return Map.of("type", "array", "description", description, "items", Map.of("type", "string"));
    }

    static Map<String, Object> uuid(String description) {
        return Map.of("type", "string", "format", "uuid", "description", description);
    }

    static Map<String, Object> date(String description) {
        return Map.of("type", "string", "format", "date", "description", description);
    }

    /** Clé d'idempotence facultative des outils qui créent ou modifient. */
    static Map<String, Object> idempotencyKey() {
        return Map.of(
                "type", "string",
                "maxLength", 255,
                "description", "Clé d'idempotence facultative : la même valeur rejoue le même appel sans doublon (à"
                        + " réutiliser pour relancer après une erreur passagère). Sans valeur, une clé est tirée au"
                        + " hasard.");
    }
}
