package com.skyrocket.core.policy;

import com.skyrocket.core.product.Offer;
import com.skyrocket.core.product.SalePrice;
import java.time.LocalDate;
import java.util.List;

/**
 * Avenant simulé, sans rien enregistrer : réponses changées, prix annuel avant et après, différence de prime au
 * prorata (positive : prime complémentaire ; négative : ristourne), avertissements des règles de souscription et
 * délivrance d'une nouvelle attestation (immatriculation changée) ; formule et garanties avant et après, et l'offre de
 * la version du contrat pour en nommer les questions.
 */
public record EndorsementSimulation(
        LocalDate effectiveOn,
        EndorsementReason reason,
        List<EndorsementChanges.Change> changes,
        SalePrice priceBefore,
        SalePrice priceAfter,
        EndorsementPremium.Lines premium,
        List<SalePrice.SaleRule> warnings,
        boolean newAttestation,
        String planBefore,
        String planAfter,
        List<String> optionsBefore,
        List<String> optionsAfter,
        Offer offer) {

    public EndorsementSimulation {
        changes = List.copyOf(changes);
        warnings = List.copyOf(warnings);
        optionsBefore = List.copyOf(optionsBefore);
        optionsAfter = List.copyOf(optionsAfter);
    }
}
