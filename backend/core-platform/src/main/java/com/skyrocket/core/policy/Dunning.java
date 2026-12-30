package com.skyrocket.core.policy;

import java.time.LocalDate;
import java.util.UUID;

/**
 * Procédure de non-paiement d'une échéance impayée (§5.7, ADR-0048) : mise en demeure, puis suspension et résiliation
 * du contrat, chacune avec sa date et sa transaction ; close au paiement ({@link #PAID}) ou quand le contrat prend
 * fin ({@link #POLICY_ENDED}).
 *
 * @param noticeDocumentId avis de mise en demeure (PDF), null s'il n'a pas pu être produit
 */
public record Dunning(
        UUID invoiceId,
        UUID policyId,
        LocalDate noticeOn,
        UUID noticeDocumentId,
        LocalDate suspendedOn,
        UUID suspensionTransactionId,
        LocalDate cancelledOn,
        UUID cancellationTransactionId,
        LocalDate closedOn,
        String outcome) {

    /** Clôture par le paiement de l'échéance. */
    public static final String PAID = "PAID";

    /** Clôture parce que le contrat a pris fin (résilié, annulé, échu) ou que l'échéance n'est plus due. */
    public static final String POLICY_ENDED = "POLICY_ENDED";

    /** Vrai tant que la procédure n'est pas close. */
    public boolean open() {
        return closedOn == null;
    }

    /** Étapes faites, pour {@link DunningSteps#next}. */
    public DunningSteps.State state() {
        return new DunningSteps.State(noticeOn, suspendedOn);
    }
}
