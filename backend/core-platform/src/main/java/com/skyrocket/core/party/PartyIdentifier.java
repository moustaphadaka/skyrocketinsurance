package com.skyrocket.core.party;

import java.time.LocalDate;
import java.util.Locale;
import java.util.Set;

/**
 * Identifiant d'un client : type, pays émetteur (ISO à deux lettres), valeur normalisée (majuscules, sans espaces
 * ni tirets) et date de fin de validité facultative.
 */
public record PartyIdentifier(String type, String country, String value, LocalDate validUntil) {

    /** Types admis. */
    public static final Set<String> TYPES = Set.of("NATIONAL_ID", "PASSPORT", "DRIVING_LICENCE", "RCCM", "TAX_ID");

    /** Pièces qui identifient une personne physique. */
    static final Set<String> PERSON_IDENTITY = Set.of("NATIONAL_ID", "PASSPORT", "DRIVING_LICENCE");

    /** Pièces qui identifient une personne morale. */
    static final Set<String> ORGANIZATION_IDENTITY = Set.of("RCCM", "TAX_ID");

    /** Valeur comparable : majuscules, sans espaces, points ni tirets. */
    public static String normalize(String value) {
        return value == null ? null : value.replaceAll("[\\s.\\-/]", "").toUpperCase(Locale.ROOT);
    }

    boolean validOn(LocalDate day) {
        return validUntil == null || !validUntil.isBefore(day);
    }
}
