package com.skyrocket.core.quote;

/** Adresse IP et appareil (en-tête {@code User-Agent}) de la requête, versés au dossier de preuve. */
public record ClientContext(String ip, String userAgent) {}
