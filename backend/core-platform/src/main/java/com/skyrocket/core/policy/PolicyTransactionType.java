package com.skyrocket.core.policy;

/** Types des transactions immuables d'un contrat (§5.6) livrées à ce lot. */
public enum PolicyTransactionType {
    NEW_BUSINESS,
    SUSPENSION,
    REINSTATEMENT,
    CANCELLATION,
    ANNULMENT,
    DUPLICATE,
    ENDORSEMENT,
    RENEWAL,
    NON_RENEWAL
}
