package com.skyrocket.core.referential;

import java.time.LocalDate;
import java.util.Map;

/**
 * Élément d'une liste pour une juridiction : code stable, parent éventuel (dans la liste des parents), libellés,
 * valeurs des attributs déclarés, période de validité et rang d'affichage.
 */
public record CodeListItem(
        String code,
        String jurisdiction,
        String parentCode,
        Labels label,
        Map<String, Object> attributes,
        LocalDate validFrom,
        LocalDate validTo,
        int rank) {

    public CodeListItem {
        attributes = attributes == null ? Map.of() : Map.copyOf(attributes);
    }
}
