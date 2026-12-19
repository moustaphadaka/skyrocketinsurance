package com.skyrocket.core.product.studio.lifecycle;

/**
 * Ce que la politique du cycle de vie sait d'une version : statut, portage par un assureur tiers, sujets
 * ({@code sub}) de l'auteur, du soumissionnaire et des auteurs des visas, empreintes visées et courante,
 * résultat des contrôles automatiques.
 */
public record VersionState(
        VersionStatus status,
        boolean thirdPartyCarrier,
        String createdBy,
        String submittedBy,
        String legalApprovedBy,
        String legalFingerprint,
        String carrierApprovedBy,
        String carrierFingerprint,
        String currentFingerprint,
        boolean checksPassed) {}
