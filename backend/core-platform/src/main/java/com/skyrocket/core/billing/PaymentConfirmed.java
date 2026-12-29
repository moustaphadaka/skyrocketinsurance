package com.skyrocket.core.billing;

import java.math.BigDecimal;
import java.util.UUID;

/**
 * Paiement confirmé, quel que soit le moyen (espèces, virement ou chèque validé, Orange Money) : publié dans la
 * transaction de la confirmation. Le sujet est le devis ({@code QUOTE}, première échéance) ou la quittance d'une
 * échéance du contrat ({@code INVOICE}), avec son libellé (référence du devis, numéro de la quittance).
 */
public record PaymentConfirmed(
        UUID paymentId,
        String subjectType,
        UUID subjectId,
        String subjectLabel,
        BigDecimal amount,
        String currency,
        String method,
        String reference) {

    /** Sujet d'un paiement de devis. */
    public static final String QUOTE = PaymentService.SUBJECT_QUOTE;

    /** Sujet d'un paiement d'échéance. */
    public static final String INVOICE = PaymentService.SUBJECT_INVOICE;

    /** Vrai si le paiement est celui d'un devis. */
    public boolean ofQuote() {
        return QUOTE.equals(subjectType);
    }

    static PaymentConfirmed of(PaymentRequest request) {
        return new PaymentConfirmed(request.id(), request.subjectType(), request.subjectId(), request.subjectLabel(),
                request.amount(), request.currency(), request.method(), request.reference());
    }
}
