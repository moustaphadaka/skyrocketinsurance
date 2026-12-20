package com.skyrocket.core.referential;

/**
 * Statut du contenu d'une liste pour une juridiction : {@code TO_VALIDATE} tant qu'il n'a pas été vérifié auprès de
 * la source officielle (§11.3, aucune valeur présumée), {@code VALIDATED} ensuite.
 */
public enum ValidationStatus {
    VALIDATED,
    TO_VALIDATE
}
