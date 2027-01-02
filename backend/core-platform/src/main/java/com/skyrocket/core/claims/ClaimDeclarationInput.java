package com.skyrocket.core.claims;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * Déclaration d'un sinistre (§6.1) : contrat, date et heure, lieu (et sa position, facultative), nature, circonstances,
 * procès-verbal et constat amiable, conducteur, puis les tiers, victimes et témoins (20 de chaque au plus).
 *
 * @param driverLicenceValid permis du conducteur valide, null si non renseigné
 * @param usageAsDeclared usage du bien conforme à la déclaration du contrat, null si non renseigné
 */
public record ClaimDeclarationInput(
        UUID policyId,
        Instant occurredAt,
        String place,
        BigDecimal latitude,
        BigDecimal longitude,
        ClaimNature nature,
        String circumstances,
        String policeReport,
        boolean amicableReport,
        String driverName,
        Boolean driverLicenceValid,
        Boolean usageAsDeclared,
        List<ThirdParty> thirdParties,
        List<Victim> victims,
        List<Witness> witnesses) {

    public ClaimDeclarationInput {
        thirdParties = thirdParties == null ? List.of() : List.copyOf(thirdParties);
        victims = victims == null ? List.of() : List.copyOf(victims);
        witnesses = witnesses == null ? List.of() : List.copyOf(witnesses);
    }

    /** Tiers en cause : nom, immatriculation, assureur et numéro de carte brune CEDEAO, chacun facultatif. */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record ThirdParty(String name, String plate, String insurer, String brownCard) {}

    /** Victime : nom, et blessée ou non. */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Victim(String name, boolean injured) {}

    /** Témoin : nom et téléphone facultatif. */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Witness(String name, String phone) {}
}
