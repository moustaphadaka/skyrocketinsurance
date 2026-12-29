package com.skyrocket.core.billing;

/** Origine d'une quittance de remboursement : ristourne d'une résiliation, ou prime d'un contrat annulé. */
public enum RefundReason {
    CANCELLATION,
    ANNULMENT
}
