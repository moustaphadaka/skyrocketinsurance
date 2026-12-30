package com.skyrocket.core.policy;

import com.skyrocket.core.policy.EndorsementChanges.Change;
import com.skyrocket.core.product.SalePrice;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import tools.jackson.databind.JsonNode;

/**
 * Proposition de renouvellement d'un contrat (§5.7) : terme proposé, mode, période (premier et dernier jour couvert
 * inclus), version de renouvellement, risque repris et conditions revues ({@code changes}), prix du terme, note,
 * préparation, puis décision et transaction de renouvellement quand elle est acceptée.
 */
public record PolicyRenewal(
        UUID id,
        UUID policyId,
        int term,
        RenewalState state,
        RenewalMode mode,
        LocalDate startsOn,
        LocalDate endsOn,
        String versionNumber,
        String plan,
        List<String> options,
        Map<String, JsonNode> inputs,
        Map<String, JsonNode> answers,
        List<Change> changes,
        SalePrice price,
        String note,
        Instant preparedAt,
        String preparedBy,
        Instant decidedAt,
        String decidedBy,
        UUID transactionId) {

    public PolicyRenewal {
        options = List.copyOf(options);
        inputs = Collections.unmodifiableMap(new LinkedHashMap<>(inputs));
        answers = Collections.unmodifiableMap(new LinkedHashMap<>(answers));
        changes = List.copyOf(changes);
    }

    /** Prime TTC du terme proposé. */
    public java.math.BigDecimal total() {
        return price.invoice().total();
    }

    public String currency() {
        return price.currency();
    }

    /** Proposition ouverte : ni acceptée, ni refusée, ni expirée, ni retirée. */
    public boolean open() {
        return state == RenewalState.PROPOSED;
    }
}
