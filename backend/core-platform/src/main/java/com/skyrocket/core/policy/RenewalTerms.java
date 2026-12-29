package com.skyrocket.core.policy;

import java.time.LocalDate;

/**
 * Termes d'un renouvellement (§5.7), Java pur : fenêtre de proposition avant l'échéance, période suivante et mode
 * (tacite reconduction pour un terme d'un an, temporaire sinon).
 */
public final class RenewalTerms {

    private static final int ONE_YEAR = 12;

    private RenewalTerms() {}

    /** Fenêtre de proposition, bornes incluses. */
    public record Window(LocalDate opensOn, LocalDate closesOn) {

        public boolean contains(LocalDate day) {
            return !day.isBefore(opensOn) && !day.isAfter(closesOn);
        }
    }

    /** Période d'assurance, du premier au dernier jour couvert inclus. */
    public record Period(LocalDate startsOn, LocalDate endsOn) {}

    /** Fenêtre de proposition : de {@code noticeDays} jours avant le dernier jour couvert à ce jour inclus. */
    public static Window window(LocalDate endsOn, int noticeDays) {
        return new Window(endsOn.minusDays(noticeDays), endsOn);
    }

    /** Période suivante : du lendemain du dernier jour couvert, pour {@code termMonths} mois. */
    public static Period next(LocalDate endsOn, int termMonths) {
        LocalDate start = endsOn.plusDays(1);
        return new Period(start, start.plusMonths(termMonths).minusDays(1));
    }

    /** Tacite reconduction pour un terme de douze mois, temporaire pour un terme plus court. */
    public static RenewalMode mode(int termMonths) {
        return termMonths == ONE_YEAR ? RenewalMode.TACIT : RenewalMode.TEMPORARY;
    }
}
