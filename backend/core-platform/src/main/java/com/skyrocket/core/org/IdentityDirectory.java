package com.skyrocket.core.org;

import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * Annuaire des identités (ADR-0028) : Keycloak en production. Chaque opération est limitée à un locataire ; un
 * utilisateur d'un autre locataire est introuvable. Les erreurs de l'annuaire deviennent
 * {@code IDENTITY_PROVIDER_UNAVAILABLE} (503, à retenter) ; un nom d'utilisateur déjà pris,
 * {@code RESOURCE_ALREADY_EXISTS}.
 */
public interface IdentityDirectory {

    /** Utilisateurs du locataire, par nom d'utilisateur. */
    List<DirectoryUser> users(UUID tenant);

    Optional<DirectoryUser> user(UUID tenant, String username);

    /** Crée l'utilisateur, actif, avec un mot de passe temporaire à changer à la première connexion, rendu ici. */
    String create(UUID tenant, NewDirectoryUser user);

    /** Fixe exactement les rôles métier de l'utilisateur et son état ; les rôles techniques ne changent pas. */
    void update(UUID tenant, String username, Set<String> roles, boolean enabled);
}
