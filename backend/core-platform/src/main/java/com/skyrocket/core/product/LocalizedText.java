package com.skyrocket.core.product;

import com.skyrocket.core.common.web.Languages;
import java.util.Objects;

/** Libellé en français (obligatoire, langue de référence) et en anglais (facultatif). */
public record LocalizedText(String fr, String en) {

    public LocalizedText {
        Objects.requireNonNull(fr, "fr");
    }

    /** Libellé dans la langue demandée ; le français à défaut de traduction. */
    public String in(String language) {
        return Languages.ENGLISH.equals(language) && en != null ? en : fr;
    }
}
