package com.skyrocket.core.quote;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Acceptation par code à usage unique ({@code skyrocket.acceptance}) : clé HMAC des condensats (base64, 32 octets au
 * moins ; vide, l'acceptation est indisponible), validité d'un code (10 min), essais avant verrouillage (5), délai avant
 * un nouveau code (60 s) et codes par heure (3).
 */
@ConfigurationProperties("skyrocket.acceptance")
record AcceptanceProperties(
        String codeKey, Duration codeValidity, Integer maxAttempts, Duration resendAfter, Integer maxCodesPerHour) {

    AcceptanceProperties {
        codeValidity = codeValidity == null ? Duration.ofMinutes(10) : codeValidity;
        maxAttempts = maxAttempts == null ? 5 : maxAttempts;
        resendAfter = resendAfter == null ? Duration.ofSeconds(60) : resendAfter;
        maxCodesPerHour = maxCodesPerHour == null ? 3 : maxCodesPerHour;
    }
}
