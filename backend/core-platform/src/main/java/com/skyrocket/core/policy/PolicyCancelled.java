package com.skyrocket.core.policy;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.UUID;

/** Contrat résilié à une date d'effet, avec son motif et sa ristourne : publié dans la transaction de résiliation. */
public record PolicyCancelled(
        UUID policyId,
        UUID partyId,
        String number,
        LocalDate effectiveOn,
        CancellationReason reason,
        BigDecimal refund,
        String currency) {}
