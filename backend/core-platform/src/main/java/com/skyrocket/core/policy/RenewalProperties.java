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
        sweep = sweep == null ? new Sweep(false, null) : sweep;
    }

    /** Tâche quotidienne des renouvellements : active ou non, et son heure ({@code cron}, en UTC ; 00:20 par défaut). */
    record Sweep(boolean enabled, String cron) {

        static final String DEFAULT_CRON = "0 20 0 * * *";

        Sweep {
            cron = cron == null || cron.isBlank() ? DEFAULT_CRON : cron;
        }
    }
}
