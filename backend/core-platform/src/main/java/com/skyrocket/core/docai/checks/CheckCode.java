package com.skyrocket.core.docai.checks;

import com.skyrocket.core.docai.policy.Severity;

/**
 * Contrôles d'une pièce, dans leur ordre d'exécution : qualité de l'image, lecture, type, champs, validité, cohérence
 * avec le dossier ; puis les motifs hors contrôle (consentement, lecture automatique indisponible, décision humaine).
 * Gravité par défaut quand la politique ne la précise pas : revue pour la confiance et les motifs hors contrôle,
 * bloquante sinon.
 */
public enum CheckCode {
    IMAGE_SIZE,
    SHARPNESS,
    READABLE,
    DOCUMENT_TYPE,
    REQUIRED_FIELDS,
    CONFIDENCE,
    NOT_EXPIRED,
    ADULT,
    MRZ,
    NAME,
    LICENCE_CATEGORY,
    PLATE,
    VIN,
    FISCAL_POWER,
    OWNER,
    CONSENT,
    AUTOMATION,
    HUMAN;

    public Severity defaultSeverity() {
        return switch (this) {
            case CONFIDENCE, CONSENT, AUTOMATION, HUMAN -> Severity.REVIEW;
            default -> Severity.BLOCKING;
        };
    }
}
