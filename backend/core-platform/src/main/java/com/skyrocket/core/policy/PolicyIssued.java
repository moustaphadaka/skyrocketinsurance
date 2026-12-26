package com.skyrocket.core.policy;

import java.time.LocalDate;
import java.util.UUID;

/** Contrat émis avec son attestation : publié dans la transaction d'émission, avec l'adresse de vérification publique. */
public record PolicyIssued(
        UUID policyId,
        UUID partyId,
        String number,
        LocalDate startsOn,
        LocalDate endsOn,
        String verificationUrl) {}
