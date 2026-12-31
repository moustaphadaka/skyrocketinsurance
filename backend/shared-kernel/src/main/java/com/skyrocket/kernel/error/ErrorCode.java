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
    PRECONDITION_FAILED(412, false, "Ressource modifiée entre-temps", "Resource changed in the meantime"),
    PRECONDITION_REQUIRED(428, false, "Version de la ressource requise", "Resource version required"),
    IDEMPOTENCY_KEY_REUSED(
            422, false, "Clé d'idempotence déjà utilisée pour une autre requête", "Idempotency key reused for another request"),
    IDEMPOTENCY_KEY_IN_USE(409, true, "Requête identique en cours de traitement", "Identical request still in progress"),
    RESOURCE_ALREADY_EXISTS(409, false, "Ressource déjà existante", "Resource already exists"),
    INVALID_STATE_TRANSITION(409, false, "Action impossible dans l'état actuel", "Action not allowed in the current state"),
    OPEN_VERSION_EXISTS(409, false, "Une version est déjà en cours", "A version is already open"),
    RESOURCE_IN_USE(409, false, "Ressource encore utilisée", "Resource still in use"),
    PRODUCT_CHECKS_FAILED(422, false, "Contrôles du produit non satisfaits", "Product checks not satisfied"),
    SEPARATION_OF_DUTIES(403, false, "Séparation des tâches", "Separation of duties"),
    AGENT_ACTION_NOT_ALLOWED(403, false, "Action interdite à un agent IA", "Action not allowed for an AI agent"),
    AGENT_DISABLED(403, false, "Agent IA arrêté", "AI agent stopped"),
    DELEGATION_EXCEEDED(403, false, "Au-delà de la délégation", "Beyond delegation"),
    PRICING_FAILED(422, false, "Tarification impossible", "Pricing failed"),
    APPROVAL_FINGERPRINT_MISMATCH(
            409, false, "Définition modifiée depuis le visa", "Definition changed since approval"),
    INTERNAL_ERROR(500, true, "Erreur interne", "Internal error"),
    IDENTITY_PROVIDER_UNAVAILABLE(503, true, "Annuaire des identités indisponible", "Identity provider unavailable"),
    PARTY_DUPLICATE_SUSPECTED(409, false, "Doublon possible", "Possible duplicate"),
    PRODUCT_NOT_SELLABLE(409, false, "Produit non commercialisable", "Product not for sale"),
    QUOTE_PRICE_CHANGED(409, false, "Prix modifié depuis la tarification", "Price changed since pricing"),
    EVIDENCE_SEAL_UNAVAILABLE(503, true, "Cachet du dossier de preuve indisponible", "Evidence seal unavailable"),
    MESSAGING_UNAVAILABLE(503, true, "Envoi des messages indisponible", "Messaging unavailable"),
    ACCEPTANCE_CODE_EXPIRED(409, false, "Code d'acceptation expiré", "Acceptance code expired"),
    CONTACT_CHANNEL_UNAVAILABLE(409, false, "Canal de contact indisponible", "Contact channel unavailable"),
    TOO_MANY_REQUESTS(429, true, "Trop de demandes", "Too many requests"),
    ACCEPTANCE_UNAVAILABLE(503, true, "Acceptation par code indisponible", "Code acceptance unavailable"),
    MERCHANT_ACCOUNT_MISSING(409, false, "Compte marchand absent", "Merchant account missing"),
    PAYMENT_UNAVAILABLE(503, true, "Paiement mobile indisponible", "Mobile payment unavailable"),
    ATTESTATION_UNAVAILABLE(503, true, "Délivrance des attestations indisponible", "Certificate issuance unavailable"),
    CASH_SESSION_REQUIRED(409, false, "Caisse fermée", "Cash desk closed"),
    CASH_CEILING_EXCEEDED(409, false, "Plafond de caisse atteint", "Cash desk ceiling reached"),
    PAYMENT_REQUIRED(409, false, "Paiement requis", "Payment required"),
    DOCUMENTS_INCOMPLETE(409, false, "Pièces du dossier incomplètes", "Dossier documents incomplete"),
    INVALID_SIGN_IN_CODE(400, false, "Code de connexion invalide", "Invalid sign-in code"),
    SIGN_IN_CODE_EXPIRED(409, false, "Code de connexion expiré", "Sign-in code expired"),
    PORTAL_UNAVAILABLE(503, true, "Espace client indisponible", "Customer portal unavailable"),
    DEVICE_NOT_TRUSTED(401, false, "Appareil non reconnu", "Device not trusted"),
    UNDERWRITING_RULE(409, false, "Règle de souscription déclenchée", "Underwriting rule triggered"),
    ADMIN_CODE_NOT_SET(409, false, "Code de validation non défini", "Validation code not set"),
    ADMIN_CODE_LOCKED(429, true, "Code de validation bloqué", "Validation code locked"),
    ON_BEHALF_NOT_NEEDED(409, false, "Validation au nom d'un autre inutile", "On-behalf validation not needed"),
    ADMIN_VALIDATION_UNAVAILABLE(503, true, "Validation au nom d'un autre indisponible",
            "On-behalf validation unavailable");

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
            case 412 -> PRECONDITION_FAILED;
            case 415 -> UNSUPPORTED_MEDIA_TYPE;
            case 428 -> PRECONDITION_REQUIRED;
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
