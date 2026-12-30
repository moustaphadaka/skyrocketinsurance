package com.skyrocket.core.policy;

import java.time.LocalDate;
import java.util.UUID;

/**
 * Garantie suspendue par la procédure de non-paiement (§5.8) : le client en est averti, avec la date de résiliation à
 * défaut de paiement. L'événement {@link PolicySuspended} de la suspension est publié aussi.
 */
public record PolicySuspendedForNonPayment(
        UUID policyId,
        UUID partyId,
        String policyNumber,
        String invoiceNumber,
        LocalDate suspendedOn,
        LocalDate cancellationOn) {}
