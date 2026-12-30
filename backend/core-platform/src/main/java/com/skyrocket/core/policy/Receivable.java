package com.skyrocket.core.policy;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.UUID;

/**
 * Échéance du portefeuille « Impayés » (§5.11) : la quittance émise en retard, son contrat et son état du jour, son
 * client, son retard, son montant, l'étape de la procédure de non-paiement et la prochaine étape prévue
 * ({@code null} quand le pack n'a pas de procédure ou que l'échéance attend la plus ancienne impayée du contrat).
 */
public record Receivable(
        UUID invoiceId,
        String invoiceNumber,
        Integer instalment,
        Integer instalments,
        UUID policyId,
        String policyNumber,
        PolicyStatus policyStatus,
        UUID partyId,
        String partyName,
        LocalDate dueDate,
        int daysOverdue,
        BigDecimal total,
        String currency,
        Stage stage,
        DunningStep nextStep,
        LocalDate nextStepOn) {

    /** Étape de la procédure : en retard sans procédure ouverte, mise en demeure, garantie suspendue. */
    public enum Stage {
        OVERDUE,
        FORMAL_NOTICE,
        SUSPENDED
    }

    /** Clé de tri et de reprise : date de l'échéance (retard décroissant), montant décroissant, quittance. */
    public record Key(LocalDate dueDate, BigDecimal total, UUID invoiceId) {

        static Key of(Receivable receivable) {
            return new Key(receivable.dueDate(), receivable.total(), receivable.invoiceId());
        }

        /** Clé lue dans un curseur {@link #encode()} ; une clé mal formée lève une exception. */
        static Key parse(String value) {
            String[] parts = value.split("\\|", -1);
            if (parts.length != 3) {
                throw new IllegalArgumentException("Clé de reprise mal formée : " + value);
            }
            return new Key(LocalDate.parse(parts[0]), new BigDecimal(parts[1]), UUID.fromString(parts[2]));
        }

        String encode() {
            return dueDate + "|" + total.toPlainString() + "|" + invoiceId;
        }
    }
}
