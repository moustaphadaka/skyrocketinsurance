package com.skyrocket.core.audit;

import com.skyrocket.core.common.security.Actor;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/**
 * Fait à journaliser.
 *
 * @param action nom de l'action, en minuscules pointées : {@code product.version.submitted}
 * @param objectType type de l'objet concerné : {@code PRODUCT_VERSION}
 * @param objectId identifiant de l'objet, ou {@code null}
 * @param objectLabel libellé lisible de l'objet : {@code AUTO-PART-GN 1.0}
 * @param actor personne à l'origine de l'action
 * @param details données de l'action (valeurs JSON : textes, nombres, booléens, listes, objets)
 */
public record AuditRecord(
        String action, String objectType, UUID objectId, String objectLabel, Actor actor, Map<String, Object> details) {

    public AuditRecord {
        Objects.requireNonNull(action, "action");
        Objects.requireNonNull(objectType, "objectType");
        Objects.requireNonNull(actor, "actor");
        details = details == null ? Map.of() : details;
    }
}
