package com.skyrocket.core.common.security;

import com.skyrocket.kernel.error.BusinessException;
import com.skyrocket.kernel.error.ErrorCode;
import com.skyrocket.kernel.error.LocalizedMessage;
import java.util.Collection;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;

/**
 * Personne à l'origine de la requête, lue dans le jeton d'accès : identifiant stable ({@code sub}), nom
 * d'utilisateur ({@code preferred_username}) et rôles métier du domaine Keycloak (ADR-0008). Les rôles
 * techniques de Keycloak ({@code offline_access}, {@code default-roles-…}) sont écartés.
 */
public record Actor(String subject, String username, Set<String> roles) {

    private static final Pattern BUSINESS_ROLE = Pattern.compile("^[A-Z][A-Z_]*$");

    public Actor {
        roles = Set.copyOf(roles);
    }

    /** Acteur de la requête courante ; à défaut de jeton, {@code AUTHENTICATION_REQUIRED}. */
    public static Actor current() {
        if (!(SecurityContextHolder.getContext().getAuthentication() instanceof JwtAuthenticationToken token)) {
            throw new BusinessException(
                    ErrorCode.AUTHENTICATION_REQUIRED,
                    LocalizedMessage.of("Un jeton d'accès valide est requis.", "A valid access token is required."));
        }
        Jwt jwt = token.getToken();
        String username = jwt.getClaimAsString("preferred_username");
        return new Actor(jwt.getSubject(), username == null ? jwt.getSubject() : username, businessRoles(jwt));
    }

    public boolean has(String role) {
        return roles.contains(role);
    }

    /** L'acteur s'il a l'un des rôles donnés ; sinon {@code ACCESS_DENIED} (403) qui nomme les rôles requis. */
    public Actor requireAnyRole(String... anyOf) {
        for (String role : anyOf) {
            if (has(role)) {
                return this;
            }
        }
        String required = String.join(", ", anyOf);
        throw new BusinessException(
                ErrorCode.ACCESS_DENIED,
                LocalizedMessage.of(
                        "Vos droits ne permettent pas cette action (rôle requis : " + required + ").",
                        "Your permissions do not allow this action (required role: " + required + ")."));
    }

    private static Set<String> businessRoles(Jwt jwt) {
        if (!(jwt.getClaims().get("realm_access") instanceof Map<?, ?> realm)
                || !(realm.get("roles") instanceof Collection<?> roles)) {
            return Set.of();
        }
        return roles.stream()
                .filter(String.class::isInstance)
                .map(String.class::cast)
                .filter(role -> BUSINESS_ROLE.matcher(role).matches())
                .collect(Collectors.toUnmodifiableSet());
    }
}
