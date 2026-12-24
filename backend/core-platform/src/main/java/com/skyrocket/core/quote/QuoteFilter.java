package com.skyrocket.core.quote;

import java.util.Set;
import java.util.UUID;

/** Filtre de la liste des devis : client, états (effectifs, EXPIRED compris), auteur ; null ou vide : tous. */
public record QuoteFilter(UUID partyId, Set<QuoteStatus> statuses, String createdBy) {

    public static final QuoteFilter ALL = new QuoteFilter(null, Set.of(), null);

    public QuoteFilter {
        statuses = statuses == null ? Set.of() : Set.copyOf(statuses);
    }
}
