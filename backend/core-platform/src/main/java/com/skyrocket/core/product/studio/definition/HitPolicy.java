package com.skyrocket.core.product.studio.definition;

/** Politique de résultat d'une table de décision, inspirée de DMN. */
public enum HitPolicy {
    /** Exactement une ligne s'applique. */
    UNIQUE,
    /** La première ligne qui s'applique, dans l'ordre de la table. */
    FIRST,
    /** La somme des résultats des lignes qui s'appliquent. */
    SUM
}
