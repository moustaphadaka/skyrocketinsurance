package com.skyrocket.core.policy;

import java.util.Set;
import java.util.UUID;

/**
 * Périmètre d'un client de l'espace client : les fiches dont son téléphone vérifié est le téléphone principal. Les
 * lectures « pour le client » ne demandent aucun rôle du back-office ; elles ne rendent que les contrats de ces fiches,
 * et 404 pour tout autre, comme pour un identifiant inconnu.
 */
public record CustomerScope(Set<UUID> partyIds) {

    public CustomerScope {
        partyIds = Set.copyOf(partyIds);
    }
}
