package com.skyrocket.core.product.studio.lifecycle;

/**
 * Actions de l'atelier sur une version : nom du gabarit HAL-FORMS, chemin relatif à la version et méthode
 * HTTP de l'opération qui l'exécute.
 */
public enum StudioAction {
    UPDATE_DEFINITION("updateDefinition", "definition", "PUT"),
    SUBMIT("submit", "submit", "POST"),
    REQUEST_LEGAL_CHANGES("requestLegalChanges", "legal-review/request-changes", "POST"),
    APPROVE_LEGAL("approveLegal", "legal-review/approve", "POST"),
    REJECT("reject", "legal-review/reject", "POST"),
    APPROVE_CARRIER("approveCarrier", "carrier-review/approve", "POST"),
    REQUEST_CARRIER_CHANGES("requestCarrierChanges", "carrier-review/request-changes", "POST"),
    PUBLISH("publish", "publish", "POST"),
    SUSPEND("suspend", "suspend", "POST"),
    REACTIVATE("reactivate", "reactivate", "POST"),
    RETIRE("retire", "retire", "POST");

    private final String templateName;
    private final String relativePath;
    private final String method;

    StudioAction(String templateName, String relativePath, String method) {
        this.templateName = templateName;
        this.relativePath = relativePath;
        this.method = method;
    }

    public String templateName() {
        return templateName;
    }

    public String relativePath() {
        return relativePath;
    }

    public String method() {
        return method;
    }
}
