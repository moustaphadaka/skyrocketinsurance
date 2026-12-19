package com.skyrocket.kernel.error;

import java.util.Objects;

/**
 * Message destiné à une personne, en français (langue de référence) et en anglais (décision n°14).
 *
 * @param fr texte français, toujours présent
 * @param en texte anglais, toujours présent
 */
public record LocalizedMessage(String fr, String en) {

    public LocalizedMessage {
        Objects.requireNonNull(fr, "fr");
        Objects.requireNonNull(en, "en");
    }

    public static LocalizedMessage of(String fr, String en) {
        return new LocalizedMessage(fr, en);
    }

    /** Texte identique dans les deux langues : code, identifiant, valeur saisie. */
    public static LocalizedMessage same(String text) {
        return new LocalizedMessage(text, text);
    }

    /** Texte dans la langue donnée ; anglais pour {@code "en"}, français sinon. */
    public String in(String language) {
        return "en".equals(language) ? en : fr;
    }
}
