package com.skyrocket.core.attestation;

import java.time.Instant;
import java.time.LocalDate;
import java.util.Objects;
import java.util.UUID;

/**
 * Demande d'attestation du contrat émis : numéro du contrat, assuré, plaque (facultative : vide pour un produit sans
 * immatriculation), produit, période de garantie (début horodaté, dernier jour couvert inclus), assureur (marque du
 * locataire), langue du document ({@code fr} ou {@code en}) et instant de délivrance, celui de l'émission du contrat.
 */
public record AttestationRequest(UUID policyId, String policyNumber, String holder, String plate, String product,
        Instant startsAt, LocalDate endsOn, String insurer, String language, Instant issuedAt) {

    public AttestationRequest {
        Objects.requireNonNull(policyId, "policyId");
        Objects.requireNonNull(policyNumber, "policyNumber");
        Objects.requireNonNull(holder, "holder");
        Objects.requireNonNull(product, "product");
        Objects.requireNonNull(startsAt, "startsAt");
        Objects.requireNonNull(endsOn, "endsOn");
        Objects.requireNonNull(insurer, "insurer");
        Objects.requireNonNull(issuedAt, "issuedAt");
        language = "en".equals(language) ? "en" : "fr";
        plate = plate == null || plate.isBlank() ? null : plate.strip();
    }
}
