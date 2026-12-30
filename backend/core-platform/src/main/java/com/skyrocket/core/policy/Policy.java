package com.skyrocket.core.policy;

import com.skyrocket.core.product.SalePrice;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import tools.jackson.databind.JsonNode;

/**
 * Contrat émis (§5.6) : numéro {@code POL-<année>-<n>}, devis d'origine, client (nom à l'émission), produit, formule,
 * options, saisie du risque et prix figés du devis (le risque et le prix courants après un avenant ou un renouvellement),
 * début de la garantie (au plus tôt au paiement confirmé), terme courant (numéro, premier et dernier jour couvert
 * inclus), émission et paiement qui l'a permise.
 */
public record Policy(
        UUID id,
        String number,
        UUID quoteId,
        String quoteReference,
        UUID partyId,
        String partyName,
        String productCode,
        String versionNumber,
        String plan,
        List<String> options,
        Map<String, JsonNode> inputs,
        Map<String, JsonNode> answers,
        SalePrice price,
        Instant startsAt,
        LocalDate termStartsOn,
        int term,
        LocalDate endsOn,
        PolicyStatus status,
        Instant issuedAt,
        String issuedBy,
        UUID paymentRequestId,
        long version) {

    public Policy {
        options = List.copyOf(options);
        inputs = Map.copyOf(inputs);
        answers = answers == null ? Map.of() : Collections.unmodifiableMap(new LinkedHashMap<>(answers));
    }

    /** Prime TTC du prix figé. */
    public BigDecimal total() {
        return price.invoice().total();
    }

    public String currency() {
        return price.currency();
    }

    /** État lu à la date donnée : un contrat en vigueur dont le dernier jour couvert est passé est {@code EXPIRED}. */
    public PolicyStatus effectiveStatus(LocalDate today) {
        return status == PolicyStatus.IN_FORCE && endsOn.isBefore(today) ? PolicyStatus.EXPIRED : status;
    }
}
