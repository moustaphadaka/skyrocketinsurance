package com.skyrocket.core.billing;

import java.math.BigDecimal;
import java.time.Instant;

/**
 * Statut d'une demande lu chez l'opérateur : {@code PENDING} (pas encore de réponse du payeur), {@code SUCCESS}
 * (paiement fait : transaction, montant, devise, instant), {@code FAILED} (refus, motif) ou {@code UNKNOWN} (demande
 * inconnue de l'opérateur ou annulée).
 */
public record GatewayStatus(
        String state, String transactionId, BigDecimal amount, String currency, Instant occurredAt, String reason) {

    public static GatewayStatus pending() {
        return new GatewayStatus("PENDING", null, null, null, null, null);
    }

    public static GatewayStatus unknown() {
        return new GatewayStatus("UNKNOWN", null, null, null, null, null);
    }
}
