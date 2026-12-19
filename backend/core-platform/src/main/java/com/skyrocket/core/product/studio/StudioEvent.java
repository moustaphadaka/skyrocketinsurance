package com.skyrocket.core.product.studio;

import java.util.Arrays;
import java.util.Locale;

/**
 * Faits de l'atelier inscrits au journal d'audit, sur l'objet {@code PRODUCT_VERSION} : nom exposé par
 * l'API (historique) et nom d'action du journal, en minuscules pointées.
 */
enum StudioEvent {
    PRODUCT_CREATED("product.created"),
    VERSION_CREATED("product.version.created"),
    DEFINITION_UPDATED("product.version.definition_updated");

    static final String OBJECT_TYPE = "PRODUCT_VERSION";

    private final String auditAction;

    StudioEvent(String auditAction) {
        this.auditAction = auditAction;
    }

    String auditAction() {
        return auditAction;
    }

    /** Nom exposé d'une action du journal ; une action inconnue de l'atelier est rendue en majuscules. */
    static String apiName(String auditAction) {
        return Arrays.stream(values())
                .filter(event -> event.auditAction.equals(auditAction))
                .map(Enum::name)
                .findFirst()
                .orElseGet(() -> auditAction.replace('.', '_').toUpperCase(Locale.ROOT));
    }
}
