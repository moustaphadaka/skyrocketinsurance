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

    private static final java.util.regex.Pattern UUID =
            java.util.regex.Pattern.compile("^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$");
    private static final java.util.regex.Pattern KEY = java.util.regex.Pattern.compile("^[\\x20-\\x7E]{1,255}$");

    /** Identifiant (UUID) obligatoire. */
    static String uuid(Map<String, Object> arguments, String name) {
        String value = requiredString(arguments, name);
        if (!UUID.matcher(value).matches()) {
            throw new IllegalArgumentException(name + " doit être un identifiant (UUID), par exemple celui rendu par"
                    + " un autre outil.");
        }
        return value;
    }

    /** Clé d'idempotence donnée par l'agent, sinon tirée au hasard. */
    static String idempotencyKey(Map<String, Object> arguments) {
        String value = optionalString(arguments, "idempotencyKey");
        if (value == null) {
            return java.util.UUID.randomUUID().toString();
        }
        if (!KEY.matcher(value).matches()) {
            throw new IllegalArgumentException("idempotencyKey : 1 à 255 caractères ASCII imprimables.");
        }
        return value;
    }

    static Boolean optionalBoolean(Map<String, Object> arguments, String name) {
        Object value = arguments.get(name);
        if (value == null) {
            return null;
        }
        if (!(value instanceof Boolean bool)) {
            throw new IllegalArgumentException(name + " doit être vrai ou faux.");
        }
        return bool;
    }

    @SuppressWarnings("unchecked")
    static Map<String, Object> optionalObject(Map<String, Object> arguments, String name) {
        Object value = arguments.get(name);
        if (value == null) {
            return null;
        }
        if (!(value instanceof Map<?, ?> map)) {
            throw new IllegalArgumentException(name + " doit être un objet JSON.");
        }
        return (Map<String, Object>) map;
    }

    static java.util.List<String> optionalStrings(Map<String, Object> arguments, String name) {
        Object value = arguments.get(name);
        if (value == null) {
            return null;
        }
        if (!(value instanceof java.util.List<?> list) || !list.stream().allMatch(String.class::isInstance)) {
            throw new IllegalArgumentException(name + " doit être une liste de textes.");
        }
        return list.stream().map(String.class::cast).toList();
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
