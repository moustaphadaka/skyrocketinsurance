package com.skyrocket.gateway.tool;

import java.util.Map;

/** Lecture des arguments d'un outil ; un argument manquant ou mal typé est refusé avant tout appel au cœur. */
final class Arguments {

    private Arguments() {}

    static String requiredString(Map<String, Object> arguments, String name) {
        String value = optionalString(arguments, name);
        if (value == null) {
            throw new IllegalArgumentException(name + " est obligatoire.");
        }
        return value;
    }

    static String optionalString(Map<String, Object> arguments, String name) {
        Object value = arguments.get(name);
        if (value == null) {
            return null;
        }
        if (!(value instanceof String text)) {
            throw new IllegalArgumentException(name + " doit être un texte.");
        }
        return text.isBlank() ? null : text.strip();
    }
}
