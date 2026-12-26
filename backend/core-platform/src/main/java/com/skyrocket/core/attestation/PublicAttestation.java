package com.skyrocket.core.attestation;

import java.time.Instant;
import java.time.LocalDate;

/**
 * Ce que montre la vérification publique d'une attestation, et rien d'autre (§5.9) : numéro, état à l'instant de la
 * vérification ({@code checkedAt}), plaque, période, assureur et date d'annulation. Ni l'assuré, ni le contrat, ni les
 * montants, ni le motif d'annulation.
 */
public record PublicAttestation(String number, AttestationStatus status, String plate, Instant startsAt,
        LocalDate endsOn, String insurer, Instant revokedAt, Instant checkedAt) {
}
