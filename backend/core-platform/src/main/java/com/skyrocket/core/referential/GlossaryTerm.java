package com.skyrocket.core.referential;

/** Terme métier du glossaire (annexe A) : nom dans l'API, libellés français et anglais, remarque. */
public record GlossaryTerm(String apiTerm, Labels labels, String remark) {

    public record Labels(String fr, String en) {}
}
