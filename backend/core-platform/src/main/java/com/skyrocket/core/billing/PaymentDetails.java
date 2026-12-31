package com.skyrocket.core.billing;

import java.util.UUID;

/**
 * Détails des paiements hors ligne : nom du payeur, référence du virement ou numéro du chèque et banque émettrice,
 * reçu et session de caisse d'un encaissement en espèces, et valideur qui a confirmé la réception (le caissier pour les
 * espèces).
 */
public record PaymentDetails(
        String payerName,
        String externalReference,
        String bankName,
        String receiptNumber,
        UUID cashSessionId,
        String confirmedBy,
        String onBehalfReason) {

    static final PaymentDetails NONE = new PaymentDetails(null, null, null, null, null, null, null);

    PaymentDetails confirmedBy(String username) {
        return new PaymentDetails(payerName, externalReference, bankName, receiptNumber, cashSessionId, username,
                onBehalfReason);
    }

    /** Motif du recours quand le déclarant valide au nom d'un autre administrateur (ADR-0049). */
    PaymentDetails onBehalf(String reason) {
        return new PaymentDetails(payerName, externalReference, bankName, receiptNumber, cashSessionId, confirmedBy,
                reason);
    }
}
