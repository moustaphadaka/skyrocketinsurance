package com.skyrocket.core.policy;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Renouvellements (§5.7, {@code skyrocket.renewals}) : préavis en jours avant le terme à partir duquel le renouvellement
 * se prépare ({@code notice-days}, 30 par défaut), et tâche quotidienne qui prépare puis renouvelle ou laisse expirer
 * les contrats ({@code sweep.enabled}).
 */
@ConfigurationProperties("skyrocket.renewals")
record RenewalProperties(Integer noticeDays, Sweep sweep) {

    static final int DEFAULT_NOTICE_DAYS = 30;

    RenewalProperties {
        noticeDays = noticeDays == null ? DEFAULT_NOTICE_DAYS : noticeDays;
        if (noticeDays < 0) {
            throw new IllegalArgumentException("skyrocket.renewals.notice-days doit être positif ou nul");
        }
        sweep = sweep == null ? new Sweep(false) : sweep;
    }

    /** Tâche quotidienne des renouvellements. */
    record Sweep(boolean enabled) {}
}
