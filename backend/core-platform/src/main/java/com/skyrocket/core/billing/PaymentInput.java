package com.skyrocket.core.billing;

import java.util.UUID;

/**
 * Demande de paiement saisie : moyen ({@code ORANGE_MONEY}, {@code CASH}, {@code BANK_TRANSFER}, {@code CHEQUE}),
 * téléphone du payeur (Orange Money), référence du virement ou numéro du chèque, banque émettrice (chèque), nom du
 * payeur (facultatif) et ce qui est payé : le devis ({@code quoteId}, première échéance) ou la quittance d'une échéance
 * du contrat ({@code invoiceId}), exactement l'un des deux.
 */
public record PaymentInput(String method, String payerPhone, String externalReference, String bankName,
        String payerName, UUID quoteId, UUID invoiceId) {

    /** Saisie sans sujet : le sujet est donné à part (devis de {@code request(actor, quoteId, input)}). */
    public PaymentInput(String method, String payerPhone, String externalReference, String bankName,
            String payerName) {
        this(method, payerPhone, externalReference, bankName, payerName, null, null);
    }

    /** Paiement Orange Money au téléphone donné. */
    public static PaymentInput mobile(String payerPhone) {
        return new PaymentInput(PaymentService.ORANGE_MONEY, payerPhone, null, null, null);
    }

    /** La même saisie pour le devis donné, la quittance éventuelle restant (deux sujets : refusé). */
    public PaymentInput forQuote(UUID quote) {
        return new PaymentInput(method, payerPhone, externalReference, bankName, payerName, quote, invoiceId);
    }

    /** La même saisie pour la quittance donnée, le devis éventuel restant (deux sujets : refusé). */
    public PaymentInput forInvoice(UUID invoice) {
        return new PaymentInput(method, payerPhone, externalReference, bankName, payerName, quoteId, invoice);
    }
}
