package com.skyrocket.core.policy;

import java.math.BigDecimal;
import java.time.Instant;

/**
 * Annulation simulée, sans rien enregistrer : motif, remboursement et sa devise, instant à partir duquel les
 * attestations sont annulées (celui de l'annulation) et état du contrat après l'annulation.
 */
public record AnnulmentSimulation(AnnulmentReason reason, BigDecimal refund, String currency,
        Instant attestationRevokedAt, PolicyStatus statusAfter) {
}
