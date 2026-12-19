package com.skyrocket.kernel.error;

import java.util.Locale;

/**
 * Codes d'erreur stables, exposés dans le champ {@code code} des réponses RFC 9457 (§9.5).
 *
 * <p>Un code publié ne change jamais de sens. Les codes propres aux modules métier (par exemple
 * {@code QUOTE_EXPIRED}) s'ajoutent avec les modules qui les produisent.
 */
public enum ErrorCode {
    VALIDATION_FAILED(400, false, "Requête invalide", "Invalid request"),
    AUTHENTICATION_REQUIRED(401, false, "Authentification requise", "Authentication required"),
    ACCESS_DENIED(403, false, "Accès refusé", "Access denied"),
    TENANT_CONTEXT_MISSING(403, false, "Locataire inconnu", "Unknown tenant"),
    RESOURCE_NOT_FOUND(404, false, "Ressource introuvable", "Resource not found"),
    METHOD_NOT_ALLOWED(405, false, "Méthode non autorisée", "Method not allowed"),
    NOT_ACCEPTABLE(406, false, "Format de réponse non disponible", "Response format not available"),
    UNSUPPORTED_MEDIA_TYPE(415, false, "Format de requête non pris en charge", "Unsupported request format"),
    INTERNAL_ERROR(500, true, "Erreur interne", "Internal error");

    private final int status;
    private final boolean retryable;
    private final String titleFr;
    private final String titleEn;

    ErrorCode(int status, boolean retryable, String titleFr, String titleEn) {
        this.status = status;
        this.retryable = retryable;
        this.titleFr = titleFr;
        this.titleEn = titleEn;
    }

    /**
     * Code générique d'un statut HTTP, pour les erreurs levées hors du code métier (routage, négociation
     * de contenu, sécurité). Les autres statuts 4xx relèvent de la validation, les 5xx d'une erreur interne.
     */
    public static ErrorCode forStatus(int status) {
        return switch (status) {
            case 401 -> AUTHENTICATION_REQUIRED;
            case 403 -> ACCESS_DENIED;
            case 404 -> RESOURCE_NOT_FOUND;
            case 405 -> METHOD_NOT_ALLOWED;
            case 406 -> NOT_ACCEPTABLE;
            case 415 -> UNSUPPORTED_MEDIA_TYPE;
            default -> status >= 400 && status < 500 ? VALIDATION_FAILED : INTERNAL_ERROR;
        };
    }

    /** Statut HTTP associé. */
    public int status() {
        return status;
    }

    /** Vrai si la même requête peut réussir plus tard sans modification. */
    public boolean retryable() {
        return retryable;
    }

    /** Identifiant d'URL du type de problème : {@code tenant-context-missing}. */
    public String slug() {
        return name().toLowerCase(Locale.ROOT).replace('_', '-');
    }

    /** Titre lisible ; anglais pour {@code "en"}, français (langue de référence) sinon. */
    public String title(String language) {
        return "en".equals(language) ? titleEn : titleFr;
    }
}
