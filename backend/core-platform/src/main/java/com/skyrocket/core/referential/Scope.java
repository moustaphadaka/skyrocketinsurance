package com.skyrocket.core.referential;

/**
 * Portée d'une liste : ses éléments pour une juridiction (code pays, ou {@code *} pour toutes), leur statut de
 * validation, la source citée et la révision, incrémentée à chaque remplacement.
 */
public record Scope(String jurisdiction, ValidationStatus status, String source, long revision, int itemCount) {

    /** Juridiction d'une liste commune à tous les pays. */
    public static final String ALL = "*";
}
