package com.skyrocket.core.org;

import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

/**
 * Délégation chiffrée et datée (§3.5), immuable : la suivante la remplace à sa date d'effet. En vigueur à une date
 * D : la dernière approuvée dont {@code validFrom <= D}. {@code onBehalfReason} : motif du recours quand le proposant
 * a décidé au nom d'un autre administrateur (ADR-0049). {@code commission} : règle d'acquisition des commissions d'une
 * organisation intermédiaire (ADR-0050), nulle sans règle.
 */
public record Delegation(
        UUID id,
        HolderType holderType,
        String holder,
        LocalDate validFrom,
        Powers powers,
        DelegationStatus status,
        String proposedBy,
        Instant proposedAt,
        String decidedBy,
        Instant decidedAt,
        String reason,
        String onBehalfReason,
        CommissionTerms commission) {

    /** Libellé du titulaire au journal : {@code USER agent}. */
    String label() {
        return holderType + " " + holder;
    }
}
