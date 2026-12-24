/**
 * Contrats (§5.6) : émis depuis un devis prêt à émettre et payé (§5.1 étape 11), avec la quittance de la première
 * échéance et, demain, l'attestation. Lit les devis, les paiements et quittances, les clients, l'organisation, les
 * documents et le dossier de preuve ; aucun module ne dépend des contrats. API publique :
 * {@link com.skyrocket.core.policy.PolicyService}.
 */
@ApplicationModule(displayName = "Contrats")
package com.skyrocket.core.policy;

import org.springframework.modulith.ApplicationModule;
