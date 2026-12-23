package com.skyrocket.core.support;

import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.JwtRequestPostProcessor;

/** Jetons de test : un utilisateur nommé, d'un locataire, avec un rôle. */
public final class TestUsers {

    private TestUsers() {}

    public static JwtRequestPostProcessor user(String username, UUID tenant, String role) {
        return jwt().jwt(token -> token.subject("sub-" + username)
                .claim("preferred_username", username)
                .claim("tenant_id", tenant.toString())
                .claim("realm_access", Map.of("roles", List.of(role))));
    }
}
