package com.skyrocket.core.billing;

/**
 * Origine d'une quittance de remboursement : ristourne d'une résiliation, prime d'un contrat annulé, ou ristourne d'un
 * avenant qui baisse la prime.
 */
public enum RefundReason {
    CANCELLATION,
    ANNULMENT,
    ENDORSEMENT
}
