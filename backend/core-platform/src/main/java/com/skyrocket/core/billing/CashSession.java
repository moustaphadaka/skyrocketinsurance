package com.skyrocket.core.billing;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.UUID;

/**
 * Session de caisse d'un caissier (§5.4) : fonds de caisse à l'ouverture, espèces encaissées ({@code cashTotal},
 * {@code receiptCount} reçus confirmés), clôture avec montant attendu, compté et écart (compté − attendu), justification
 * et bordereau de dépôt, approbation par un administrateur qui n'est pas le caissier.
 */
public record CashSession(
        UUID id,
        String cashier,
        CashSessionStatus status,
        String currency,
        BigDecimal openingFloat,
        Instant openedAt,
        BigDecimal cashTotal,
        int receiptCount,
        Instant closedAt,
        BigDecimal expectedAmount,
        BigDecimal countedAmount,
        BigDecimal discrepancy,
        String justification,
        String depositReference,
        Instant approvedAt,
        String approvedBy,
        String approvalComment,
        String onBehalfReason,
        Instant updatedAt,
        long version) {

    /** Libellé du journal et des tâches : « caisse de agent du 2026-12-24 ». */
    public String label() {
        return "caisse de " + cashier + " du " + openedAt.atZone(ZoneOffset.UTC).toLocalDate();
    }

    /** Fonds de caisse plus espèces encaissées : ce que le tiroir doit contenir. */
    public BigDecimal expectedNow() {
        return openingFloat.add(cashTotal);
    }
}
