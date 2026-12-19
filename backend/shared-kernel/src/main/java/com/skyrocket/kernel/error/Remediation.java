package com.skyrocket.kernel.error;

/**
 * Piste de résolution exploitable par une machine (§9.5).
 *
 * @param action identifiant de l'action, par exemple {@code requestReferral}
 * @param description explication lisible, en français et en anglais
 * @param method méthode HTTP à appeler, ou {@code null}
 * @param href cible à appeler, ou {@code null}
 */
public record Remediation(String action, LocalizedMessage description, String method, String href) {}
