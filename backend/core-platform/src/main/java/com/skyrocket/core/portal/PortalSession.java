package com.skyrocket.core.portal;

import com.skyrocket.core.common.tenancy.TenantResolutionFilter;
import com.skyrocket.kernel.error.BusinessException;
import com.skyrocket.kernel.error.ErrorCode;
import com.skyrocket.kernel.error.LocalizedMessage;
import java.util.UUID;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;

/** Client connecté à l'espace client : locataire et téléphone vérifié, lus dans son jeton du portail. */
record PortalSession(UUID tenantId, String phone) {

    /** Session de la requête courante ; 401 si la requête ne porte pas un jeton du portail. */
    static PortalSession current() {
        if (SecurityContextHolder.getContext().getAuthentication() instanceof JwtAuthenticationToken token
                && PortalTokens.ISSUER.equals(token.getToken().getClaimAsString("iss"))) {
            return new PortalSession(
                    UUID.fromString(token.getToken().getClaimAsString(TenantResolutionFilter.TENANT_CLAIM)),
                    token.getToken().getSubject());
        }
        throw new BusinessException(ErrorCode.AUTHENTICATION_REQUIRED, LocalizedMessage.of(
                "Connectez-vous à votre espace client.", "Sign in to your customer area."));
    }
}
