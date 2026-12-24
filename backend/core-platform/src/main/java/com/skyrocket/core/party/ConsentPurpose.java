package com.skyrocket.core.party;

/** Finalités d'un consentement (§5.1 étape 1). */
public enum ConsentPurpose {
    /** Traitement des données personnelles, nécessaire au contrat. */
    DATA_PROCESSING,
    /** Communications commerciales. */
    MARKETING,
    /** Traitement automatisé des pièces par l'IA documentaire. */
    AUTOMATED_DOCUMENT_PROCESSING
}
