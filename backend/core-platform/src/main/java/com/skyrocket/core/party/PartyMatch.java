package com.skyrocket.core.party;

import java.time.LocalDate;
import java.util.Set;
import java.util.UUID;

/** Client trouvé par une recherche ou par le contrôle des doublons, avec son score (0 à 1) et ses raisons. */
public record PartyMatch(
        UUID id,
        String displayName,
        PartyKind kind,
        String primaryPhone,
        LocalDate birthDate,
        KycLevel kycLevel,
        double score,
        Set<MatchReason> reasons) {

    public PartyMatch {
        reasons = Set.copyOf(reasons);
    }
}
