package com.skyrocket.core.billing;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/**
 * Reçu d'un encaissement en espèces dans une session de caisse ; {@code quoteId} et {@code quoteReference} désignent
 * le sujet réglé ({@code subjectType}) : le devis, ou la quittance d'une échéance.
 */
public record CashReceipt(
        UUID paymentId,
        String reference,
        String receiptNumber,
        String subjectType,
        UUID quoteId,
        String quoteReference,
        BigDecimal amount,
        String currency,
        String payerName,
        Instant confirmedAt) {}
