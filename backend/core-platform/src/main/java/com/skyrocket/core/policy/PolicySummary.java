package com.skyrocket.core.policy;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

/** Contrat dans une liste : numéro, devis, client, produit, formule, période, état et prime TTC. */
public record PolicySummary(
        UUID id,
        String number,
        UUID quoteId,
        String quoteReference,
        UUID partyId,
        String partyName,
        String productCode,
        String versionNumber,
        String plan,
        Instant startsAt,
        LocalDate endsOn,
        PolicyStatus status,
        BigDecimal total,
        String currency,
        Instant issuedAt,
        String issuedBy) {

    /** État lu à la date donnée (voir {@link Policy#effectiveStatus(LocalDate)}). */
    public PolicyStatus effectiveStatus(LocalDate today) {
        return status == PolicyStatus.IN_FORCE && endsOn.isBefore(today) ? PolicyStatus.EXPIRED : status;
    }
}
