package com.skyrocket.core.product;

import com.skyrocket.core.common.web.Languages;
import java.util.Objects;

/** Libellé en français (obligatoire, langue de référence) et en anglais (facultatif). */
record LocalizedText(String fr, String en) {

    LocalizedText {
        Objects.requireNonNull(fr, "fr");
    }

    /** Libellé dans la langue demandée ; le français à défaut de traduction. */
    String in(String language) {
        return Languages.ENGLISH.equals(language) && en != null ? en : fr;
    }
}
