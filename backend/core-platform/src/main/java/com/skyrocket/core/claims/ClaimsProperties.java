package com.skyrocket.core.claims;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Sinistres ({@code skyrocket.claims}) : seuil du sinistre précoce, en jours après la prise d'effet du contrat
 * ({@code early-claim-days}, 30 par défaut). En deçà, la garantie est à vérifier par un gestionnaire.
 */
@ConfigurationProperties("skyrocket.claims")
record ClaimsProperties(Integer earlyClaimDays) {

    static final int DEFAULT_EARLY_CLAIM_DAYS = 30;

    ClaimsProperties {
        earlyClaimDays = earlyClaimDays == null ? DEFAULT_EARLY_CLAIM_DAYS : earlyClaimDays;
        if (earlyClaimDays < 0) {
            throw new IllegalArgumentException("skyrocket.claims.early-claim-days doit être positif ou nul");
        }
    }
}
