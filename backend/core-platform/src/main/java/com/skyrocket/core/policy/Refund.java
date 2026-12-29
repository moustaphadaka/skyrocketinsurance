package com.skyrocket.core.policy;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;

/**
 * Ristourne d'une résiliation (§5.6) : prime nette × jours non courus ÷ jours de la période, arrondie au franc
 * inférieur. Les jours non courus vont de la date d'effet au dernier jour couvert inclus, bornés à la période ; rien
 * pour le non-paiement. Taxes et accessoires ne sont pas remboursés (à valider par la DJ et la Finance).
 */
public record Refund(BigDecimal amount, String currency, long unexpiredDays, long termDays) {

    /** Ristourne de la résiliation au {@code effectiveOn} d'un contrat couvrant {@code termStart}–{@code endsOn}. */
    public static Refund cancellation(BigDecimal netPremium, String currency, LocalDate termStart, LocalDate endsOn,
            LocalDate effectiveOn, CancellationReason reason) {
        long termDays = ChronoUnit.DAYS.between(termStart, endsOn) + 1;
        LocalDate from = effectiveOn.isBefore(termStart) ? termStart : effectiveOn;
        long unexpired = Math.max(0, Math.min(termDays, ChronoUnit.DAYS.between(from, endsOn) + 1));
        BigDecimal amount = reason.refundable() && termDays > 0
                ? netPremium.multiply(BigDecimal.valueOf(unexpired))
                        .divide(BigDecimal.valueOf(termDays), 0, RoundingMode.DOWN)
                : BigDecimal.ZERO;
        return new Refund(amount, currency, unexpired, termDays);
    }
}
