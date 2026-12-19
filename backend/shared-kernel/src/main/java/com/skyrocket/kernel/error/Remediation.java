package com.skyrocket.kernel.error;

/**
 * Piste de résolution exploitable par une machine (§9.5).
 *
 * @param action identifiant de l'action, par exemple {@code requestReferral}
 * @param description explication lisible
 * @param method méthode HTTP à appeler, ou {@code null}
 * @param href cible à appeler, ou {@code null}
 */
public record Remediation(String action, String description, String method, String href) {}
