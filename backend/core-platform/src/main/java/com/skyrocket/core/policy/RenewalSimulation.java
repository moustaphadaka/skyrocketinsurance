package com.skyrocket.core.policy;

import com.skyrocket.core.policy.EndorsementChanges.Change;
import com.skyrocket.core.product.Offer;
import com.skyrocket.core.product.SalePrice;
import java.time.LocalDate;
import java.util.List;

/**
 * Renouvellement simulé (§5.7) : terme proposé, mode, période (premier et dernier jour couvert inclus), version avant
 * et après, prix du terme courant et du terme proposé, conditions revues, avertissements des règles et offre de la
 * version de renouvellement (pour en nommer les questions).
 */
public record RenewalSimulation(
        int term,
        RenewalMode mode,
        LocalDate startsOn,
        LocalDate endsOn,
        String versionBefore,
        String versionAfter,
        SalePrice priceBefore,
        SalePrice priceAfter,
        List<Change> changes,
        List<SalePrice.SaleRule> warnings,
        Offer offer) {

    public RenewalSimulation {
        changes = List.copyOf(changes);
        warnings = List.copyOf(warnings);
    }
}
