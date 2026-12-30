package com.skyrocket.core.policy;

import com.skyrocket.core.referential.JurisdictionPack;
import com.skyrocket.core.referential.JurisdictionPacks;
import java.util.Optional;
import org.springframework.stereotype.Component;

/** Délais de la procédure de non-paiement du pack d'un prix figé, s'il en porte une (§5.11). */
@Component
class DunningProcedures {

    private final JurisdictionPacks packs;

    DunningProcedures(JurisdictionPacks packs) {
        this.packs = packs;
    }

    /** Procédure du pack {@code jurisdiction}/{@code version} ; vide sans pack, pack inconnu ou pack sans procédure. */
    Optional<DunningSteps.Procedure> of(String jurisdiction, String version) {
        if (jurisdiction == null || version == null) {
            return Optional.empty();
        }
        return packs.find(jurisdiction, version)
                .flatMap(JurisdictionPack::nonPaymentProcedure)
                .map(rules -> new DunningSteps.Procedure(rules.formalNoticeAfterDays(), rules.suspensionAfterDays(),
                        rules.cancellationAfterDays()));
    }

    /** Procédure du pack du prix figé du contrat. */
    Optional<DunningSteps.Procedure> of(Policy policy) {
        var pack = policy.price().pack();
        return pack == null ? Optional.empty() : of(pack.jurisdiction(), pack.version());
    }
}
