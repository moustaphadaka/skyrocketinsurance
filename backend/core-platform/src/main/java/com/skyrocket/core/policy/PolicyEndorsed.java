package com.skyrocket.core.policy;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.UUID;

/**
 * Contrat modifié par avenant à une date d'effet, avec la différence de prime au prorata (positive : prime
 * complémentaire ; négative : ristourne ; nulle : aucune quittance) : publié dans la transaction de l'avenant.
 */
public record PolicyEndorsed(
        UUID policyId,
        UUID partyId,
        String number,
        LocalDate effectiveOn,
        BigDecimal totalChange,
        String currency) {}
