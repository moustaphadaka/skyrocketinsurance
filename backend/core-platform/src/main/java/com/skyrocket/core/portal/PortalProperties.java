package com.skyrocket.core.portal;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Espace client ({@code skyrocket.portal}) : clé HMAC des codes et des adresses, clé de signature des jetons du client
 * (base64, 32 octets au moins ; sans elles, l'espace client est indisponible), validité d'un code (10 min), essais
 * avant verrouillage (5), délai avant un nouveau code (60 s), codes par numéro et par heure (5), demandes par adresse
 * et par heure (20), validité d'une session (30 min) et d'un appareil de confiance (90 jours).
 */
@ConfigurationProperties("skyrocket.portal")
record PortalProperties(
        String codeKey,
        String tokenKey,
        Duration codeValidity,
        Integer maxAttempts,
        Duration resendAfter,
        Integer maxCodesPerHour,
        Integer maxRequestsPerAddressPerHour,
        Duration sessionValidity,
        Duration deviceValidity) {

    PortalProperties {
        codeValidity = codeValidity == null ? Duration.ofMinutes(10) : codeValidity;
        maxAttempts = maxAttempts == null ? 5 : maxAttempts;
        resendAfter = resendAfter == null ? Duration.ofSeconds(60) : resendAfter;
        maxCodesPerHour = maxCodesPerHour == null ? 5 : maxCodesPerHour;
        maxRequestsPerAddressPerHour = maxRequestsPerAddressPerHour == null ? 20 : maxRequestsPerAddressPerHour;
        sessionValidity = sessionValidity == null ? Duration.ofMinutes(30) : sessionValidity;
        deviceValidity = deviceValidity == null ? Duration.ofDays(90) : deviceValidity;
    }
}
