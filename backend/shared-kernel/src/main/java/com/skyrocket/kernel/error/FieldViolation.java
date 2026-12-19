package com.skyrocket.kernel.error;

/**
 * Champ ou paramètre en cause dans une erreur.
 *
 * @param pointer pointeur JSON (RFC 6901), par exemple {@code /limit}
 * @param code code stable de la violation, par exemple {@code OUT_OF_RANGE}
 * @param message explication lisible
 */
public record FieldViolation(String pointer, String code, String message) {}
