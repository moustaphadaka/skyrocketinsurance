package com.skyrocket.core.policy;

import com.skyrocket.core.billing.InvoiceSettlement.Lines;
import java.math.BigDecimal;
import java.time.Instant;

/**
 * Annulation simulée, sans rien enregistrer : motif, remboursement et sa devise, instant à partir duquel les
 * attestations sont annulées (celui de l'annulation), état du contrat après l'annulation, et ce qu'elle ferait des
 * quittances (§5.8) : échéances annulées et remboursement émis (nul : rien à rembourser).
 */
public record AnnulmentSimulation(AnnulmentReason reason, BigDecimal refund, String currency,
        Instant attestationRevokedAt, PolicyStatus statusAfter, Lines refundDue, int cancelledInvoices) {
}
