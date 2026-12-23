package com.skyrocket.core.org;

import java.util.UUID;

/** Entité légale d'un locataire : pays, devise et rôle dans la distribution (§3.3). */
public record LegalEntity(UUID id, String code, String name, String country, String currency, EntityRole role) {}
