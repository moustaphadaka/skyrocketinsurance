package com.skyrocket.core.policy;

import java.util.UUID;

/** Filtre de la liste des contrats : client, devis d'origine (chacun facultatif). */
public record PolicyFilter(UUID partyId, UUID quoteId) {}
