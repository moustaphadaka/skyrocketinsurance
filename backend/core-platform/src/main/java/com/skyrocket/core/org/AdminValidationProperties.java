package com.skyrocket.core.org;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Validation « au nom de » ({@code skyrocket.admin-validation}) : clé HMAC des empreintes des codes des administrateurs
 * (base64, 32 octets au moins ; vide, la validation au nom d'un autre est indisponible), codes faux de suite avant le
 * blocage (5) et durée du blocage (15 min).
 */
@ConfigurationProperties("skyrocket.admin-validation")
record AdminValidationProperties(String codeKey, Integer maxAttempts, Duration lockDuration) {

    AdminValidationProperties {
        maxAttempts = maxAttempts == null ? 5 : maxAttempts;
        lockDuration = lockDuration == null ? Duration.ofMinutes(15) : lockDuration;
    }
}
