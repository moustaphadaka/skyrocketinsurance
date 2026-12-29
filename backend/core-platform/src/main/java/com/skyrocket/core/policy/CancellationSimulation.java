package com.skyrocket.core.policy;

import com.skyrocket.core.billing.InvoiceSettlement.Lines;
import java.time.Instant;
import java.time.LocalDate;

/**
 * Résiliation simulée, sans rien enregistrer (§5.6) : date d'effet, motif, ristourne au prorata, instant à partir duquel
 * l'attestation serait annulée (minuit UTC de la date d'effet), état du contrat à cette date une fois résilié, et ce
 * qu'elle ferait des quittances (§5.8) : échéances annulées et remboursement émis (nul : rien à rembourser).
 */
public record CancellationSimulation(
        LocalDate effectiveOn,
        CancellationReason reason,
        Refund refund,
        Instant attestationRevokedFrom,
        PolicyStatus statusAfter,
        Lines refundDue,
        int cancelledInvoices) {}
