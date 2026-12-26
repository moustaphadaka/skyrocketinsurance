package com.skyrocket.core.quote;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.UUID;

/** Devis émis au client : publié dans la transaction d'émission (notification au client, §8.7). */
public record QuoteIssued(
        UUID quoteId,
        UUID partyId,
        String reference,
        BigDecimal premium,
        String currency,
        LocalDate validUntil,
        String issuedBy) {}
