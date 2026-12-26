package com.skyrocket.core.billing;

import java.math.BigDecimal;
import java.time.Instant;

/**
 * Réponse de l'opérateur sur une demande : notification reçue ({@code NOTIFICATION}) ou résultat d'interrogation
 * ({@code POLL}, {@code eventId} = {@code poll:<référence>:<statut>}). {@code status} : {@code SUCCESS} ou
 * {@code FAILED}. {@code payload} : corps reçu, gardé pour une notification orpheline.
 */
public record PaymentNotification(
        String provider,
        String eventId,
        String reference,
        String transactionId,
        String status,
        BigDecimal amount,
        String currency,
        Instant occurredAt,
        String reason,
        String source,
        String payload) {}
