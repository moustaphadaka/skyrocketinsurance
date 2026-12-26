package com.skyrocket.core.billing;

/**
 * Demande de paiement saisie : moyen ({@code ORANGE_MONEY}, {@code CASH}, {@code BANK_TRANSFER}, {@code CHEQUE}),
 * téléphone du payeur (Orange Money), référence du virement ou numéro du chèque, banque émettrice (chèque) et nom du
 * payeur (facultatif).
 */
public record PaymentInput(String method, String payerPhone, String externalReference, String bankName,
        String payerName) {

    /** Paiement Orange Money au téléphone donné. */
    public static PaymentInput mobile(String payerPhone) {
        return new PaymentInput(PaymentService.ORANGE_MONEY, payerPhone, null, null, null);
    }
}
