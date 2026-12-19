package com.skyrocket.kernel.error;

/**
 * Champ ou paramètre en cause dans une erreur.
 *
 * @param pointer pointeur JSON (RFC 6901), par exemple {@code /limit}, ou {@code /headers/If-Match}
 * @param code code stable de la violation, par exemple {@code OUT_OF_RANGE}
 * @param message explication lisible, en français et en anglais
 */
public record FieldViolation(String pointer, String code, LocalizedMessage message) {}
