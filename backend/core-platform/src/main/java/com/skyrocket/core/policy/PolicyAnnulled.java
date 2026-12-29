package com.skyrocket.core.policy;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.UUID;

/**
 * Contrat annulé depuis son début, avec son motif et le remboursement de la prime : publié dans la transaction
 * d'annulation.
 */
public record PolicyAnnulled(
        UUID policyId,
        UUID partyId,
        String number,
        LocalDate startsOn,
        AnnulmentReason reason,
        BigDecimal refund,
        String currency) {}
