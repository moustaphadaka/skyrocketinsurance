package com.skyrocket.core.policy;

import java.time.LocalDate;
import java.util.UUID;

/**
 * Contrat remis en vigueur à une date d'effet, avec son terme (reporté ou non) et l'adresse de vérification de la
 * nouvelle attestation : publié dans la transaction de remise en vigueur.
 */
public record PolicyReinstated(
        UUID policyId,
        UUID partyId,
        String number,
        LocalDate effectiveOn,
        LocalDate endsOn,
        String verificationUrl) {}
