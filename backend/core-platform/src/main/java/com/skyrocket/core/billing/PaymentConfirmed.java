package com.skyrocket.core.billing;

import java.math.BigDecimal;
import java.util.UUID;

/**
 * Paiement d'un devis confirmé, quel que soit le moyen (espèces, virement ou chèque validé, Orange Money) : publié dans
 * la transaction de la confirmation.
 */
public record PaymentConfirmed(
        UUID paymentId,
        UUID quoteId,
        String quoteReference,
        BigDecimal amount,
        String currency,
        String method,
        String reference) {

    static PaymentConfirmed of(PaymentRequest request) {
        return new PaymentConfirmed(request.id(), request.subjectId(), request.subjectLabel(), request.amount(),
                request.currency(), request.method(), request.reference());
    }
}
