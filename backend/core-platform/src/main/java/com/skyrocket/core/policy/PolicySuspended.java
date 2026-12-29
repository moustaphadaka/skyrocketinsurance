package com.skyrocket.core.policy;

import java.time.LocalDate;
import java.util.UUID;

/** Contrat suspendu à une date d'effet, avec son motif : publié dans la transaction de suspension. */
public record PolicySuspended(
        UUID policyId,
        UUID partyId,
        String number,
        LocalDate effectiveOn,
        SuspensionReason reason) {}
