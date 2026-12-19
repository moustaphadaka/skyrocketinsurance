package com.skyrocket.core.product.studio;

import com.skyrocket.core.product.studio.lifecycle.StudioAction;
import java.util.Arrays;
import java.util.Locale;

/**
 * Faits de l'atelier inscrits au journal d'audit, sur l'objet {@code PRODUCT_VERSION} : nom exposé par
 * l'API (historique) et nom d'action du journal, en minuscules pointées.
 */
enum StudioEvent {
    PRODUCT_CREATED("product.created"),
    VERSION_CREATED("product.version.created"),
    DEFINITION_UPDATED("product.version.definition_updated"),
    VERSION_SUBMIT("product.version.submit"),
    VERSION_REQUEST_LEGAL_CHANGES("product.version.request_legal_changes"),
    VERSION_APPROVE_LEGAL("product.version.approve_legal"),
    VERSION_REJECT("product.version.reject"),
    VERSION_APPROVE_CARRIER("product.version.approve_carrier"),
    VERSION_REQUEST_CARRIER_CHANGES("product.version.request_carrier_changes"),
    VERSION_PUBLISH("product.version.publish"),
    VERSION_SUSPEND("product.version.suspend"),
    VERSION_REACTIVATE("product.version.reactivate"),
    VERSION_RETIRE("product.version.retire");

    static final String OBJECT_TYPE = "PRODUCT_VERSION";

    private final String auditAction;

    StudioEvent(String auditAction) {
        this.auditAction = auditAction;
    }

    /** Fait journalisé par une transition : {@code VERSION_<ACTION>}. */
    static StudioEvent of(StudioAction transition) {
        return valueOf("VERSION_" + transition.name());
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
