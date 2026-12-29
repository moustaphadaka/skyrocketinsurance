package com.skyrocket.core.policy;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

/**
 * Transaction immuable d'un contrat (§5.6, ADR-0006) : numéro d'ordre dans le contrat, type, date d'effet,
 * enregistrement (instant et auteur), motif et note éventuels, ristourne éventuelle et sa devise, terme du contrat
 * après la transaction, avenant produit.
 */
public record PolicyTransaction(
        UUID id,
        UUID policyId,
        int sequence,
        PolicyTransactionType type,
        LocalDate effectiveOn,
        Instant recordedAt,
        String recordedBy,
        String reason,
        String note,
        BigDecimal refund,
        String currency,
        LocalDate endsOn,
        UUID documentId) {

    /** La même transaction, avec l'avenant produit. */
    public PolicyTransaction withDocument(UUID document) {
        return new PolicyTransaction(id, policyId, sequence, type, effectiveOn, recordedAt, recordedBy, reason, note,
                refund, currency, endsOn, document);
    }
}
