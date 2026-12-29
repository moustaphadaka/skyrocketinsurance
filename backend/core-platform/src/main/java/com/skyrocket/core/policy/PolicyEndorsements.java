package com.skyrocket.core.policy;

import com.skyrocket.core.product.Offer;
import java.util.Map;
import java.util.UUID;

/**
 * Avenants d'un contrat par identifiant de transaction, et offre de la version du contrat pour nommer les questions,
 * la formule et les garanties (nulle sans avenant).
 */
public record PolicyEndorsements(Offer offer, Map<UUID, PolicyEndorsement> byTransaction) {

    static final PolicyEndorsements NONE = new PolicyEndorsements(null, Map.of());

    public PolicyEndorsements {
        byTransaction = Map.copyOf(byTransaction);
    }

    /** Avenant de la transaction, nul pour une autre transaction. */
    public PolicyEndorsement of(UUID transactionId) {
        return byTransaction.get(transactionId);
    }
}
