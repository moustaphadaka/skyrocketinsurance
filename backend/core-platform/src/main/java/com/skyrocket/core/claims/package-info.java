/**
 * Sinistres (§6) : déclaration d'un sinistre sur un contrat (premier avis, §6.1), vérification automatique de la
 * garantie (§6.2), ouverture du dossier ou refus motivé de la prise en charge (§6.3). Lit les contrats, les quittances,
 * les garanties des produits et le pack juridictionnel ; ouvre des tâches et écrit au journal. Aucun module ne dépend
 * des sinistres. API publique : {@link com.skyrocket.core.claims.Claims}.
 */
@ApplicationModule(displayName = "Sinistres")
package com.skyrocket.core.claims;

import org.springframework.modulith.ApplicationModule;
