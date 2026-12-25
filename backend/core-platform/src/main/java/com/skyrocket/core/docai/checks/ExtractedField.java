package com.skyrocket.core.docai.checks;

/** Champ lu sur une pièce : valeur (nulle si illisible) et confiance de la lecture entre 0 et 1. */
public record ExtractedField(String value, double confidence) {

    /** Vrai si la valeur est présente et non vide. */
    public boolean present() {
        return value != null && !value.isBlank();
    }
}
