package com.skyrocket.core.policy;

import java.time.Instant;
import java.time.LocalDate;

/**
 * Résiliation simulée, sans rien enregistrer (§5.6) : date d'effet, motif, ristourne au prorata, instant à partir duquel
 * l'attestation serait annulée (minuit UTC de la date d'effet) et état du contrat à cette date une fois résilié.
 */
public record CancellationSimulation(
        LocalDate effectiveOn,
        CancellationReason reason,
        Refund refund,
        Instant attestationRevokedFrom,
        PolicyStatus statusAfter) {}
