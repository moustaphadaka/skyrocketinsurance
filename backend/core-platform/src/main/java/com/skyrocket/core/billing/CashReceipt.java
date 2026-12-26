package com.skyrocket.core.billing;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/** Reçu d'un encaissement en espèces dans une session de caisse. */
public record CashReceipt(
        UUID paymentId,
        String reference,
        String receiptNumber,
        UUID quoteId,
        String quoteReference,
        BigDecimal amount,
        String currency,
        String payerName,
        Instant confirmedAt) {}
