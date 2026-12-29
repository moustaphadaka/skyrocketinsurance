package com.skyrocket.core.attestation;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.UUID;

/**
 * Attestation d'assurance du locataire courant : numéro {@code ATT-année-n}, contrat, assuré, plaque (absente si le
 * devis n'en porte pas), produit, période (début horodaté, dernier jour couvert inclus), assureur, délivrance et,
 * le cas échéant, annulation (horodatage, auteur, motif).
 */
public record Attestation(UUID id, String number, UUID policyId, String policyNumber, String holder, String plate,
        String product, Instant startsAt, LocalDate endsOn, String insurer, Instant issuedAt, String issuedBy,
        Instant revokedAt, String revokedBy, String revocationReason, long version) {

    /** Annulation enregistrée, immédiate ou programmée (résiliation ou suspension à venir), quelle que soit la période. */
    public boolean revoked() {
        return revokedAt != null;
    }

    /**
     * État à l'instant {@code now} : annulée à partir de l'instant d'annulation (une annulation programmée laisse
     * l'attestation valide jusque-là) ; sinon pas encore valide avant le début, expirée à partir de minuit UTC le
     * lendemain du dernier jour couvert, valide entre les deux.
     */
    public AttestationStatus status(Instant now) {
        if (revoked() && !now.isBefore(revokedAt)) {
            return AttestationStatus.REVOKED;
        }
        if (now.isBefore(startsAt)) {
            return AttestationStatus.NOT_YET_VALID;
        }
        if (!now.isBefore(endsOn.plusDays(1).atStartOfDay(ZoneOffset.UTC).toInstant())) {
            return AttestationStatus.EXPIRED;
        }
        return AttestationStatus.VALID;
    }
}
