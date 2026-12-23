package com.skyrocket.core.org;

import java.util.Set;

/** Utilisateur de l'annuaire des identités : identité, état et rôles métier (en majuscules). */
public record DirectoryUser(
        String username, String firstName, String lastName, String email, boolean enabled, Set<String> roles) {

    public DirectoryUser {
        roles = Set.copyOf(roles);
    }
}
