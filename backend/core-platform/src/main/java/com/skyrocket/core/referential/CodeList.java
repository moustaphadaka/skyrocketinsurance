package com.skyrocket.core.referential;

import java.util.List;
import java.util.UUID;

/**
 * Liste de codes d'un référentiel commun (§11.5) : découpage administratif, catégories d'usage, marques et modèles,
 * types de pièces, jours fériés… Les parents des éléments appartiennent à {@code parentList} : la liste elle-même
 * pour une hiérarchie, une autre liste pour un rattachement (le modèle à sa marque), aucune sinon.
 */
public record CodeList(
        UUID id,
        String code,
        Labels label,
        Labels description,
        String parentList,
        List<Attribute> attributes,
        List<Scope> scopes) {

    public CodeList {
        attributes = List.copyOf(attributes);
        scopes = List.copyOf(scopes);
    }

    /** Vrai si les parents des éléments sont des éléments de la même liste. */
    public boolean hierarchical() {
        return code.equals(parentList);
    }
}
