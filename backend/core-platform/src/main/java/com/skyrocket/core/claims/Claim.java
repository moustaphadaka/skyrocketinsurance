package com.skyrocket.core.claims;

import com.skyrocket.core.claims.ClaimDeclarationInput.ThirdParty;
import com.skyrocket.core.claims.ClaimDeclarationInput.Victim;
import com.skyrocket.core.claims.ClaimDeclarationInput.Witness;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * Sinistre déclaré (§6.1 à §6.3) : sa déclaration, le contrat recopié à la déclaration, les vérifications de la
 * garantie figées à ce moment, son état et la décision (motif codé du refus, explication, auteur et instant).
 */
public record Claim(
        UUID id,
        String number,
        UUID policyId,
        String policyNumber,
        UUID partyId,
        String partyName,
        String productCode,
        String versionNumber,
        ClaimNature nature,
        Instant occurredAt,
        Instant declaredAt,
        String declaredBy,
        String channel,
        String place,
        BigDecimal latitude,
        BigDecimal longitude,
        String circumstances,
        String policeReport,
        boolean amicableReport,
        String driverName,
        Boolean driverLicenceValid,
        Boolean usageAsDeclared,
        List<ThirdParty> thirdParties,
        List<Victim> victims,
        List<Witness> witnesses,
        ClaimStatus status,
        List<CoverageCheck> checks,
        RejectionReason rejectionReason,
        String decisionMotive,
        String decidedBy,
        Instant decidedAt,
        long version) {

    public Claim {
        thirdParties = List.copyOf(thirdParties);
        victims = List.copyOf(victims);
        witnesses = List.copyOf(witnesses);
        checks = List.copyOf(checks);
    }

    /** Vrai si une vérification de la garantie a échoué : l'ouverture demande alors un motif. */
    public boolean anyCheckFailed() {
        return checks.stream().anyMatch(check -> check.outcome() == CheckOutcome.FAILED);
    }
}
