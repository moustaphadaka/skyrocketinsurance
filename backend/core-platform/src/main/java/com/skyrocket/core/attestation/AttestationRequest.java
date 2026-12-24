package com.skyrocket.core.attestation;

import java.time.Instant;
import java.time.LocalDate;
import java.util.Objects;
import java.util.UUID;

/**
 * Demande d'attestation du contrat émis : numéro du contrat, assuré, plaque (facultative : vide pour un produit sans
 * immatriculation), produit, période de garantie (début horodaté, dernier jour couvert inclus), assureur (marque du
 * locataire) et langue du document ({@code fr} ou {@code en}).
 */
public record AttestationRequest(UUID policyId, String policyNumber, String holder, String plate, String product,
        Instant startsAt, LocalDate endsOn, String insurer, String language) {

    public AttestationRequest {
        Objects.requireNonNull(policyId, "policyId");
        Objects.requireNonNull(policyNumber, "policyNumber");
        Objects.requireNonNull(holder, "holder");
        Objects.requireNonNull(product, "product");
        Objects.requireNonNull(startsAt, "startsAt");
        Objects.requireNonNull(endsOn, "endsOn");
        Objects.requireNonNull(insurer, "insurer");
        language = "en".equals(language) ? "en" : "fr";
        plate = plate == null || plate.isBlank() ? null : plate.strip();
    }
}
