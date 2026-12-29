package com.skyrocket.core.attestation;

import com.skyrocket.core.audit.AuditRecord;
import com.skyrocket.core.audit.AuditTrail;
import com.skyrocket.core.common.ApiProperties;
import com.skyrocket.core.common.security.Actor;
import com.skyrocket.core.common.tenancy.TenantContext;
import com.skyrocket.core.document.Documents;
import com.skyrocket.core.document.StoredDocument;
import com.skyrocket.kernel.error.BusinessException;
import com.skyrocket.kernel.error.ErrorCode;
import com.skyrocket.kernel.error.FieldViolation;
import com.skyrocket.kernel.error.LocalizedMessage;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.LongConsumer;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Attestations d'assurance (§5.9) : délivrance à l'émission du contrat (numéro, PDF à QR code, journal), lecture,
 * annulation par l'administrateur et vérification publique par l'adresse signée, sans jeton ni locataire de requête.
 */
@Service
public class Attestations {

    static final String OBJECT_TYPE = "ATTESTATION";
    static final String SUBJECT_TYPE = "POLICY";
    static final String TENANT_ADMIN = "TENANT_ADMIN";
    static final String[] ISSUERS = {"UNDERWRITER", TENANT_ADMIN};
    static final String[] READERS = {"UNDERWRITER", "BROKER", TENANT_ADMIN};
    static final int REASON_MAX = 500;

    private final AttestationRepository repository;
    private final VerificationSignature signatures;
    private final Documents documents;
    private final AuditTrail audit;
    private final ApiProperties api;
    private final TransactionTemplate readOnly;
    private final Clock clock = Clock.systemUTC();

    Attestations(AttestationRepository repository, VerificationSignature signatures, Documents documents,
            AuditTrail audit, ApiProperties api, PlatformTransactionManager transactionManager) {
        this.repository = repository;
        this.signatures = signatures;
        this.documents = documents;
        this.audit = audit;
        this.api = api;
        this.readOnly = new TransactionTemplate(transactionManager);
        this.readOnly.setReadOnly(true);
    }

    /** Attestation délivrée et son PDF, rangé parmi les documents du contrat. */
    public record Issued(Attestation attestation, StoredDocument document) {
    }

    /**
     * Délivre l'attestation du contrat, dans la transaction d'émission : agent souscripteur ou administrateur ; numéro,
     * PDF (sujet {@code POLICY}, type {@code ATTESTATION}) portant le QR code de l'adresse de vérification, journal
     * {@code attestation.issued}. 503 {@code ATTESTATION_UNAVAILABLE} sans clé de vérification.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public Issued issue(Actor actor, AttestationRequest request) {
        actor.requireAnyRole(ISSUERS);
        signatures.requireAvailable();
        Instant now = request.issuedAt();
        Attestation attestation = repository.insert(new Attestation(null,
                repository.nextNumber(now.atZone(ZoneOffset.UTC).getYear()), request.policyId(),
                request.policyNumber(), request.holder(), request.plate(), request.product(), request.startsAt(),
                request.endsOn(), request.insurer(), now, actor.username(), null, null, null, 0));
        StoredDocument document = documents.generate(SUBJECT_TYPE, request.policyId(), AttestationDocuments.KIND,
                AttestationDocuments.fileName(attestation.number(), request.language()),
                AttestationDocuments.content(request.language(), attestation, verificationUrl(attestation)), now,
                actor.username());
        Map<String, Object> details = new LinkedHashMap<>();
        details.put("policy", attestation.policyNumber());
        details.put("plate", attestation.plate());
        details.put("startsAt", attestation.startsAt().toString());
        details.put("endsOn", attestation.endsOn().toString());
        details.put("document", document.sha256());
        audit.record(new AuditRecord("attestation.issued", OBJECT_TYPE, attestation.id(), attestation.number(), actor,
                details));
        return new Issued(attestation, document);
    }

    /**
     * Duplicata de l'attestation la plus récente du contrat (§5.6), dans la transaction du contrat : agent souscripteur
     * ou administrateur ; même numéro et même QR code de vérification, PDF de type {@code ATTESTATION_DUPLICATE} rangé
     * parmi les documents du contrat, journal {@code attestation.duplicated}. 409 {@code INVALID_STATE_TRANSITION} sans
     * attestation, ou pour une attestation annulée ou échue à cet instant : un duplicata ne la fait pas revivre.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public Issued duplicate(Actor actor, UUID policyId, String language, String reason, Instant now) {
        actor.requireAnyRole(ISSUERS);
        signatures.requireAvailable();
        TenantContext.require();
        Attestation attestation = repository.latestForPolicy(policyId).orElseThrow(() -> new BusinessException(
                ErrorCode.INVALID_STATE_TRANSITION, LocalizedMessage.of(
                        "Ce contrat n'a pas d'attestation dont délivrer un duplicata.",
                        "This policy has no certificate to duplicate.")));
        AttestationStatus status = attestation.status(now);
        if (status == AttestationStatus.REVOKED || status == AttestationStatus.EXPIRED) {
            throw new BusinessException(ErrorCode.INVALID_STATE_TRANSITION, LocalizedMessage.of(
                    "L'attestation " + attestation.number() + " est "
                            + (status == AttestationStatus.REVOKED ? "annulée" : "échue")
                            + " : aucun duplicata n'en est délivré.",
                    "Certificate " + attestation.number() + " is " + status.name()
                            + ": no duplicate can be issued."));
        }
        StoredDocument document = documents.generate(SUBJECT_TYPE, policyId, AttestationDocuments.DUPLICATE_KIND,
                AttestationDocuments.duplicateFileName(attestation.number(), language),
                AttestationDocuments.duplicate(language, attestation, verificationUrl(attestation), now, reason), now,
                actor.username());
        Map<String, Object> details = new LinkedHashMap<>();
        details.put("policy", attestation.policyNumber());
        details.put("reason", reason);
        details.put("document", document.sha256());
        audit.record(new AuditRecord("attestation.duplicated", OBJECT_TYPE, attestation.id(), attestation.number(),
                actor, details));
        return new Issued(attestation, document);
    }

    /** Liens d'action de l'attestation pour l'acteur : {@code revoke} pour l'administrateur tant qu'elle est valide. */
    public boolean canRevoke(Actor actor, Attestation attestation) {
        return actor.has(TENANT_ADMIN) && !attestation.revoked();
    }

    /** État de l'attestation à cet instant. */
    public AttestationStatus statusNow(Attestation attestation) {
        return attestation.status(clock.instant());
    }

    /** Attestation la plus récente du contrat, dans le locataire courant : rôles de lecture des contrats. */
    @Transactional(readOnly = true)
    public Optional<Attestation> forPolicy(Actor actor, UUID policyId) {
        actor.requireAnyRole(READERS);
        TenantContext.require();
        return repository.latestForPolicy(policyId);
    }

    /**
     * Attestation la plus récente du contrat, dans le locataire courant, sans rôle : pour l'espace client, une fois
     * établi par le module policy que le contrat est celui du client connecté.
     */
    @Transactional(readOnly = true)
    public Optional<Attestation> forCustomerPolicy(UUID policyId) {
        TenantContext.require();
        return repository.latestForPolicy(policyId);
    }

    /** Attestation du locataire courant ; 404 si elle est inconnue. */
    @Transactional(readOnly = true)
    public Attestation find(Actor actor, UUID id) {
        actor.requireAnyRole(READERS);
        return existing(id, false);
    }

    /**
     * Annule l'attestation : administrateur seulement, version vérifiée par {@code precondition}, motif obligatoire
     * (500 caractères au plus). Une attestation déjà annulée : 409 {@code INVALID_STATE_TRANSITION}. La vérification
     * publique affiche aussitôt « annulée » ; journal {@code attestation.revoked}.
     */
    @Transactional
    public Attestation revoke(Actor actor, UUID id, LongConsumer precondition, String reason) {
        actor.requireAnyRole(TENANT_ADMIN);
        Attestation current = existing(id, true);
        precondition.accept(current.version());
        if (current.revoked()) {
            throw new BusinessException(ErrorCode.INVALID_STATE_TRANSITION, LocalizedMessage.of(
                    "L'attestation " + current.number() + " est déjà annulée.",
                    "Certificate " + current.number() + " is already cancelled."));
        }
        String motive = reason == null ? "" : reason.strip();
        if (motive.isEmpty() || motive.length() > REASON_MAX) {
            throw new BusinessException(ErrorCode.VALIDATION_FAILED, LocalizedMessage.of(
                    "Le motif d'annulation est obligatoire.", "A cancellation reason is required."),
                    List.of(new FieldViolation("/reason", motive.isEmpty() ? "REQUIRED" : "TOO_LONG",
                            LocalizedMessage.of("Motif de 1 à " + REASON_MAX + " caractères.",
                                    "Reason of 1 to " + REASON_MAX + " characters."))),
                    List.of());
        }
        Instant now = clock.instant();
        if (!repository.revoke(id, current.version(), now, actor.username(), motive)) {
            throw new BusinessException(ErrorCode.PRECONDITION_FAILED, LocalizedMessage.of(
                    "L'attestation " + current.number() + " a changé entre-temps.",
                    "Certificate " + current.number() + " changed in the meantime."));
        }
        Map<String, Object> details = new LinkedHashMap<>();
        details.put("policy", current.policyNumber());
        details.put("reason", motive);
        audit.record(new AuditRecord("attestation.revoked", OBJECT_TYPE, id, current.number(), actor, details));
        return repository.find(id).orElseThrow();
    }

    /**
     * Annule, à compter de l'instant {@code effective} (minuit UTC de la date d'effet, éventuellement à venir), les
     * attestations du contrat encore valides à cet instant : résiliation ou suspension du contrat (ADR-0006). La
     * vérification publique les dit valides jusque-là, annulées ensuite. Agent souscripteur ou administrateur, dans la
     * transaction du contrat ; journal {@code attestation.revoked}. Rend les attestations annulées.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public List<Attestation> revokeFrom(Actor actor, UUID policyId, Instant effective, String reason) {
        actor.requireAnyRole(ISSUERS);
        TenantContext.require();
        List<Attestation> revoked = new java.util.ArrayList<>();
        for (Attestation attestation : repository.revocableFrom(policyId, effective)) {
            repository.revokeFrom(attestation.id(), effective, actor.username(), reason);
            Map<String, Object> details = new LinkedHashMap<>();
            details.put("policy", attestation.policyNumber());
            details.put("reason", reason);
            details.put("effectiveAt", effective.toString());
            audit.record(new AuditRecord("attestation.revoked", OBJECT_TYPE, attestation.id(), attestation.number(),
                    actor, details));
            revoked.add(repository.find(attestation.id()).orElseThrow());
        }
        return revoked;
    }

    /** Adresse publique de vérification portée par le QR code : {@code {api}/verify/attestations/{id}?s={signature}}. */
    public String verificationUrl(Attestation attestation) {
        return api.baseUrl() + "/verify/attestations/" + attestation.id() + "?s=" + signatures.sign(attestation.id());
    }

    /**
     * Vérification publique, sans jeton : vide pour une signature absente ou fausse comme pour une attestation
     * inconnue ; sinon le strict nécessaire et l'état à cet instant. Le locataire est retrouvé par la correspondance.
     */
    public Optional<PublicAttestation> verify(UUID id, String signature) {
        if (!signatures.matches(id, signature)) {
            return Optional.empty();
        }
        Optional<UUID> tenant = repository.tenantOf(id);
        if (tenant.isEmpty()) {
            return Optional.empty();
        }
        Instant now = clock.instant();
        return TenantContext.callAs(tenant.get(), () -> readOnly.execute(status -> repository.find(id)))
                .map(found -> new PublicAttestation(found.number(), found.status(now), found.plate(),
                        found.startsAt(), found.endsOn(), found.insurer(), found.revokedAt(), now));
    }

    private Attestation existing(UUID id, boolean forUpdate) {
        TenantContext.require();
        return (forUpdate ? repository.findForUpdate(id) : repository.find(id))
                .orElseThrow(() -> new BusinessException(ErrorCode.RESOURCE_NOT_FOUND, LocalizedMessage.of(
                        "Aucune attestation " + id + " dans votre locataire.",
                        "No certificate " + id + " in your tenant.")));
    }
}
