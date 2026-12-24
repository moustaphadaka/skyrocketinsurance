package com.skyrocket.core.attestation;

import java.time.Instant;
import java.time.LocalDate;

/**
 * Ce que montre la vérification publique d'une attestation, et rien d'autre (§5.9) : numéro, état, plaque, période,
 * assureur et date d'annulation. Ni l'assuré, ni le contrat, ni les montants.
 */
public record PublicAttestation(String number, AttestationStatus status, String plate, Instant startsAt,
        LocalDate endsOn, String insurer, Instant revokedAt) {
}
