package com.skyrocket.core.policy;

import com.skyrocket.core.billing.Invoice;
import com.skyrocket.core.billing.PaymentRequest;
import com.skyrocket.core.billing.PaymentService.Proposal;
import java.util.List;
import java.util.Set;

/**
 * Quittance d'un contrat lue par un acteur : ses demandes de paiement (les plus récentes d'abord), le paiement qu'il
 * peut demander ({@code null} sinon) et les actions qui lui sont permises ({@link #REQUEST_PAYMENT},
 * {@link #RECORD_REFUND}), avec son suivi (relances et procédure de non-paiement).
 */
public record PolicyInvoice(Invoice invoice, List<PaymentRequest> payments, Proposal proposal, Set<String> actions,
        InvoiceFollowUp followUp) {

    public static final String REQUEST_PAYMENT = "requestPayment";
    public static final String RECORD_REFUND = "recordInvoiceRefund";

    public PolicyInvoice {
        payments = List.copyOf(payments);
        actions = Set.copyOf(actions);
    }
}
