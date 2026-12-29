/**
 * Espace client (§5.12, décision n°13, ADR-0042) : application publique aux couleurs du locataire, où le client se
 * connecte par un code à usage unique reçu sur son téléphone et consulte ses contrats, attestations, documents,
 * quittances et paiements. Dépend de l'organisation (annuaire et marque), des clients, des messages, des contrats et
 * des paiements ; aucun module n'en dépend.
 */
@ApplicationModule(displayName = "Espace client")
package com.skyrocket.core.portal;

import org.springframework.modulith.ApplicationModule;
