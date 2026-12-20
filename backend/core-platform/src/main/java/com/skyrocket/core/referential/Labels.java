package com.skyrocket.core.referential;

import java.util.Objects;

/** Libellé en français et en anglais (§2.6). */
public record Labels(String fr, String en) {

    public Labels {
        Objects.requireNonNull(fr, "fr");
        Objects.requireNonNull(en, "en");
    }

    /** Libellé dans la langue demandée ({@code en}, sinon le français). */
    public String in(String language) {
        return "en".equals(language) ? en : fr;
    }
}
