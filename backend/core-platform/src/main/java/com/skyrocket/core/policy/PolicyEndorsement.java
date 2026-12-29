package com.skyrocket.core.policy;

import com.skyrocket.core.product.SalePrice;
import java.util.List;
import java.util.UUID;

/**
 * Avenant tarifé enregistré (§5.6) : sa transaction et son numéro (la séquence de la transaction), son motif, les
 * réponses changées, la formule, les garanties et le prix avant et après, la différence de prime au prorata (signée :
 * prime complémentaire si positive, ristourne si négative) et la quittance émise, nulle si la différence est nulle.
 */
public record PolicyEndorsement(
        UUID transactionId,
        int sequence,
        EndorsementReason reason,
        List<EndorsementChanges.Change> changes,
        String planBefore,
        String planAfter,
        List<String> optionsBefore,
        List<String> optionsAfter,
        SalePrice priceBefore,
        SalePrice priceAfter,
        EndorsementPremium.Lines premium,
        UUID invoiceId) {

    public PolicyEndorsement {
        changes = List.copyOf(changes);
        optionsBefore = List.copyOf(optionsBefore);
        optionsAfter = List.copyOf(optionsAfter);
    }
}
