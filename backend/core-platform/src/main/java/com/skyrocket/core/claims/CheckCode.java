package com.skyrocket.core.claims;

/** Vérifications automatiques de la garantie (§6.2), dans l'ordre où elles sont faites. */
public enum CheckCode {
    /** Contrat en vigueur à la date et à l'heure du sinistre. */
    IN_FORCE,
    /** Primes échues payées avant le sinistre. */
    PREMIUM_PAID,
    /** Garantie souscrite répondant à la nature du sinistre, avec plafonds et franchises. */
    COVERAGE,
    /** Exclusion probable : conducteur sans permis valide, usage non déclaré. */
    EXCLUSION,
    /** Délai légal de déclaration du pack. */
    DECLARATION_DELAY,
    /** Sinistre précoce, peu après la prise d'effet. */
    EARLY_CLAIM
}
