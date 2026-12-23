package com.skyrocket.core.org;

import java.util.Set;

/** Utilisateur à créer dans l'annuaire, avec ses rôles métier. */
public record NewDirectoryUser(String username, String firstName, String lastName, String email, Set<String> roles) {

    public NewDirectoryUser {
        roles = Set.copyOf(roles);
    }
}
