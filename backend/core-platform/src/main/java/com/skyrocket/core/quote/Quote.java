package com.skyrocket.core.quote;

import com.skyrocket.core.product.SalePrice;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import tools.jackson.databind.JsonNode;

/**
 * Révision d'un devis (§5.2) : numéro et révision, client, version de produit, saisie du risque, date d'effet, état
 * stocké, prix figé à la tarification (nul en brouillon), validité et émission, révision qui la remplace.
 */
public record Quote(
        UUID id,
        String number,
        int revision,
        UUID partyId,
        String productCode,
        String versionNumber,
        String plan,
        List<String> options,
        Map<String, JsonNode> inputs,
        LocalDate effectiveDate,
        QuoteStatus status,
        SalePrice price,
        LocalDate validUntil,
        Instant issuedAt,
        String issuedBy,
        UUID supersededBy,
        Instant createdAt,
        String createdBy,
        Instant updatedAt,
        String updatedBy,
        long version) {

    public Quote {
        options = List.copyOf(options);
        inputs = Map.copyOf(inputs);
    }

    /** Brouillon neuf, à insérer. */
    public static Quote draft(
            String number,
            int revision,
            UUID partyId,
            String productCode,
            String versionNumber,
            String plan,
            List<String> options,
            Map<String, JsonNode> inputs,
            LocalDate effectiveDate,
            String createdBy) {
        return new Quote(null, number, revision, partyId, productCode, versionNumber, plan, options, inputs,
                effectiveDate, QuoteStatus.DRAFT, null, null, null, null, null, null, createdBy, null, null, 0);
    }

    /** « DEV-2027-000001 R1 ». */
    public String reference() {
        return number + " R" + revision;
    }

    /** Prime TTC du prix figé, nulle sans prix. */
    public BigDecimal total() {
        return price == null ? null : price.invoice().total();
    }

    /** État lu à la date donnée : un devis émis dont la validité est passée est {@code EXPIRED}. */
    public QuoteStatus effectiveStatus(LocalDate today) {
        return status == QuoteStatus.ISSUED && validUntil != null && validUntil.isBefore(today)
                ? QuoteStatus.EXPIRED
                : status;
    }

    /** Nouvelle saisie du risque : retour au brouillon, prix effacé. */
    public Quote withRisk(String newPlan, List<String> newOptions, Map<String, JsonNode> newInputs, LocalDate newEffect,
            String by) {
        return new Quote(id, number, revision, partyId, productCode, versionNumber, newPlan, newOptions, newInputs,
                newEffect, QuoteStatus.DRAFT, null, null, null, null, null, createdAt, createdBy, null, by, version);
    }

    /** Prix figé : {@code PRICED}. */
    public Quote priced(SalePrice newPrice, String by) {
        return new Quote(id, number, revision, partyId, productCode, versionNumber, plan, options, inputs, effectiveDate,
                QuoteStatus.PRICED, newPrice, null, null, null, null, createdAt, createdBy, null, by, version);
    }

    /** Émis jusqu'à la date de validité incluse. */
    public Quote issued(LocalDate until, Instant at, String by) {
        return new Quote(id, number, revision, partyId, productCode, versionNumber, plan, options, inputs, effectiveDate,
                QuoteStatus.ISSUED, price, until, at, by, null, createdAt, createdBy, null, by, version);
    }

    /** Remplacé par la révision {@code next}. */
    public Quote superseded(UUID next, String by) {
        return new Quote(id, number, revision, partyId, productCode, versionNumber, plan, options, inputs, effectiveDate,
                QuoteStatus.SUPERSEDED, price, validUntil, issuedAt, issuedBy, next, createdAt, createdBy, null, by,
                version);
    }

    /** Abandonné. */
    public Quote cancelled(String by) {
        return new Quote(id, number, revision, partyId, productCode, versionNumber, plan, options, inputs, effectiveDate,
                QuoteStatus.CANCELLED, price, validUntil, issuedAt, issuedBy, supersededBy, createdAt, createdBy, null,
                by, version);
    }

    /** Révision suivante, en brouillon, avec la même saisie. */
    public Quote nextRevision(String by) {
        return draft(number, revision + 1, partyId, productCode, versionNumber, plan, options, inputs, effectiveDate, by);
    }
}
