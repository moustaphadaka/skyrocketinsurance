/**
 * IA documentaire (§7, ADR-0012, ADR-0013) : pièces du dossier de souscription, lecture par un modèle multimodal
 * derrière un port, contrôles déterministes et politique de décision versionnée (« le modèle lit, les règles
 * décident »), verrou du dossier avant l'émission. Dépend du socle commun, du journal, des documents, des devis, des
 * clients et des tâches ; le contrat en dépend. API publique : {@link com.skyrocket.core.docai.DocumentPieces}.
 */
@ApplicationModule(displayName = "IA documentaire")
package com.skyrocket.core.docai;

import org.springframework.modulith.ApplicationModule;
