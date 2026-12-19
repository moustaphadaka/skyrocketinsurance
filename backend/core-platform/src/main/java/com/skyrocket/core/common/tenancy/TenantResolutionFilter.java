package com.skyrocket.core.common.tenancy;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.Optional;
import java.util.UUID;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Lit la revendication {@code tenant_id} du jeton d'accès et rend le locataire courant pendant la
 * requête. Une revendication absente ou qui n'est pas un UUID laisse la requête sans locataire.
 */
public class TenantResolutionFilter extends OncePerRequestFilter {

    public static final String TENANT_CLAIM = "tenant_id";

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        Optional<UUID> tenant = tenantFromToken();
        if (tenant.isEmpty()) {
            chain.doFilter(request, response);
            return;
        }
        try (TenantContext.Scope scope = TenantContext.open(tenant.get())) {
            chain.doFilter(request, response);
        }
    }

    private static Optional<UUID> tenantFromToken() {
        if (!(SecurityContextHolder.getContext().getAuthentication() instanceof JwtAuthenticationToken token)) {
            return Optional.empty();
        }
        Object claim = token.getToken().getClaims().get(TENANT_CLAIM);
        if (!(claim instanceof String value)) {
            return Optional.empty();
        }
        try {
            UUID id = UUID.fromString(value);
            // UUID.fromString tolère des formes abrégées : on exige la forme canonique.
            return id.toString().equalsIgnoreCase(value) ? Optional.of(id) : Optional.empty();
        } catch (IllegalArgumentException notAUuid) {
            return Optional.empty();
        }
    }
}
