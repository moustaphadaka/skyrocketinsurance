package com.skyrocket.core.policy;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.UUID;

/**
 * Contrat renouvelé pour un nouveau terme (§5.7), du {@code startsOn} au {@code endsOn} inclus, pour la prime TTC du
 * terme : publié dans la transaction du renouvellement.
 */
public record PolicyRenewed(
        UUID policyId,
        UUID partyId,
        String number,
        LocalDate startsOn,
        LocalDate endsOn,
        BigDecimal total,
        String currency) {}
