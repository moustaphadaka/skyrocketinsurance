package com.skyrocket.core.docai.claude;

import com.skyrocket.core.docai.DocumentType;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Schéma JSON de la sortie attendue pour un type de pièce (sortie structurée, ADR-0013) : type détecté (les quatre types
 * ou {@code OTHER}), lisibilité, champs du type (valeur ou nulle, confiance de 0 à 1) et lignes MRZ ; aucune propriété
 * supplémentaire.
 */
final class ExtractionSchemas {

    static final String VERSION = "2026.1";

    private ExtractionSchemas() {}

    static String version(DocumentType type) {
        return type.name() + "-" + VERSION;
    }

    static Map<String, Object> forType(DocumentType type) {
        List<String> detected = new ArrayList<>();
        for (DocumentType candidate : DocumentType.values()) {
            detected.add(candidate.name());
        }
        detected.add("OTHER");
        Map<String, Object> fieldProperties = new LinkedHashMap<>();
        List<String> names = new ArrayList<>(type.requiredFields());
        names.addAll(type.optionalFields());
        for (String name : names) {
            fieldProperties.put(name, object(Map.of(
                    "value", Map.of("type", List.of("string", "null")),
                    "confidence", Map.of("type", "number"))));
        }
        Map<String, Object> properties = new LinkedHashMap<>();
        properties.put("detectedType", Map.of("type", "string", "enum", detected));
        properties.put("readable", Map.of("type", "boolean"));
        properties.put("fields", object(fieldProperties));
        properties.put("mrz", Map.of("type", "array", "items", Map.of("type", "string")));
        return object(properties);
    }

    private static Map<String, Object> object(Map<String, Object> properties) {
        Map<String, Object> schema = new LinkedHashMap<>();
        schema.put("type", "object");
        schema.put("properties", properties);
        schema.put("required", List.copyOf(properties.keySet()));
        schema.put("additionalProperties", false);
        return schema;
    }
}
