package com.skyrocket.core.org;

import java.util.UUID;

/**
 * Marque d'un locataire lue sans locataire de requête, par son code public (espace client, décision n°16) : nom
 * affiché et couleur principale, ceux du locataire tant que l'administrateur n'en a pas défini.
 */
public record PublicBrand(UUID tenantId, String code, String name, String primaryColor) {}
