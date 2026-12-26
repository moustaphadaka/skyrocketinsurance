package com.skyrocket.core.org;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Marque du locataire courant (§3.8) pour les autres modules : nom d'affichage et couleur, ceux du locataire tant que
 * l'administrateur n'en a pas défini. Les documents remis au client la portent en en-tête.
 */
@Service
public class Branding {

    private final OrganizationService organizations;

    Branding(OrganizationService organizations) {
        this.organizations = organizations;
    }

    @Transactional(readOnly = true)
    public Brand current() {
        return organizations.brand();
    }
}
