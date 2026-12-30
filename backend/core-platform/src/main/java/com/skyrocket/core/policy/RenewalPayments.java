package com.skyrocket.core.policy;

import com.skyrocket.core.billing.InvoicePaid;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

/**
 * Acceptation du renouvellement (§5.7) : le paiement de la première échéance d'un terme proposé renouvelle le contrat,
 * dans la transaction du lettrage. Les autres échéances, et celles d'un terme déjà accepté, ne changent rien.
 */
@Component
class RenewalPayments {

    private final PolicyRenewals renewals;

    RenewalPayments(PolicyRenewals renewals) {
        this.renewals = renewals;
    }

    @EventListener
    void on(InvoicePaid paid) {
        if (paid.term() == null || paid.instalment() == null || paid.instalment() != 1) {
            return;
        }
        renewals.acceptPaid(paid.subjectId(), paid.term());
    }
}
