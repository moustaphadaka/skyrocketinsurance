package com.skyrocket.core.policy;

import com.skyrocket.core.billing.ReminderSchedule;
import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Relances et procédure de non-paiement (§5.8, §5.11, {@code skyrocket.receivables}) : décalages des relances en jours
 * par rapport à l'échéance ({@code reminder-offsets}, « -30,-7,-1,1 » par défaut : avis d'échéance trente, sept et un
 * jour avant, relance le lendemain), tâche quotidienne ({@code sweep.enabled}, {@code sweep.cron}) et passe à la
 * demande de développement ({@code dev-sweep}, jamais en production).
 */
@ConfigurationProperties("skyrocket.receivables")
record ReceivablesProperties(String reminderOffsets, Sweep sweep, boolean devSweep) {

    static final String DEFAULT_OFFSETS = "-30,-7,-1,1";

    ReceivablesProperties {
        reminderOffsets = reminderOffsets == null || reminderOffsets.isBlank() ? DEFAULT_OFFSETS : reminderOffsets;
        ReminderSchedule.parse(reminderOffsets);
        sweep = sweep == null ? new Sweep(false, null) : sweep;
    }

    /** Décalages des relances, croissants, sans doublon. */
    List<Integer> offsets() {
        return ReminderSchedule.parse(reminderOffsets);
    }

    /** Premier décalage après l'échéance (la relance qui ouvre la tâche d'appel), ou nul s'il n'y en a pas. */
    Integer firstOverdue() {
        return offsets().stream().filter(offset -> offset > 0).findFirst().orElse(null);
    }

    /** Tâche quotidienne des relances et de la procédure : active ou non, et son heure ({@code cron}, UTC ; 00:40). */
    record Sweep(boolean enabled, String cron) {

        static final String DEFAULT_CRON = "0 40 0 * * *";

        Sweep {
            cron = cron == null || cron.isBlank() ? DEFAULT_CRON : cron;
        }
    }
}
