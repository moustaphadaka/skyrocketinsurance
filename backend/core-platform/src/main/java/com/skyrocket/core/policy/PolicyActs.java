package com.skyrocket.core.policy;

import static com.skyrocket.core.policy.PolicyService.OBJECT_TYPE;

import com.skyrocket.core.common.security.Actor;
import com.skyrocket.core.common.tenancy.TenantContext;
import com.skyrocket.core.document.Documents;
import com.skyrocket.core.document.StoredDocument;
import com.skyrocket.core.org.Branding;
import com.skyrocket.core.org.PermissionAction;
import com.skyrocket.core.org.PermissionDecision;
import com.skyrocket.core.org.PermissionService;
import com.skyrocket.core.party.PartyService;
import com.skyrocket.core.policy.PolicyTimeline.Segment;
import com.skyrocket.core.product.Offer;
import com.skyrocket.kernel.error.BusinessException;
import com.skyrocket.kernel.error.ErrorCode;
import com.skyrocket.kernel.error.FieldViolation;
import com.skyrocket.kernel.error.LocalizedMessage;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.stereotype.Component;

/**
 * Briques communes des actes de gestion du contrat (§5.6, §5.7) : lecture du contrat, verrou de son en-tête, pouvoir de
 * résilier, enregistrement d'une transaction avec son avenant PDF, motif et note.
 */
@Component
class PolicyActs {

    static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("dd/MM/yyyy");
    static final int NOTE_MAX = 500;

    private final PolicyRepository policies;
    private final PolicyLedger ledger;
    private final PermissionService permissions;
    private final Documents documents;
    private final PartyService parties;
    private final Branding branding;
    private final Clock clock = Clock.systemUTC();

    PolicyActs(PolicyRepository policies, PolicyLedger ledger, PermissionService permissions, Documents documents,
            PartyService parties, Branding branding) {
        this.policies = policies;
        this.ledger = ledger;
        this.permissions = permissions;
        this.documents = documents;
        this.parties = parties;
        this.branding = branding;
    }

    /** Transaction enregistrée, son avenant, et la langue et la marque dans lesquelles il est rendu. */
    record Recorded(PolicyTransaction transaction, StoredDocument endorsement, String language, String brand) {}

    /** Contrat du locataire courant : 404 sinon. */
    Policy existing(UUID policyId) {
        TenantContext.require();
        return policies.find(policyId).orElseThrow(() -> new BusinessException(ErrorCode.RESOURCE_NOT_FOUND,
                LocalizedMessage.of("Aucun contrat " + policyId + " dans votre locataire.",
                        "No policy " + policyId + " in your tenant.")));
    }

    /**
     * Verrouille l'en-tête du contrat en incrémentant sa version lue : de deux transactions concurrentes, la seconde
     * attend la première puis est refusée (412 {@code PRECONDITION_FAILED}).
     */
    void lock(Policy policy) {
        if (!policies.touch(policy.id(), policy.version())) {
            throw new BusinessException(ErrorCode.PRECONDITION_FAILED, LocalizedMessage.of(
                    "Le contrat " + policy.number() + " a changé entre-temps : relisez-le avant de recommencer.",
                    "Policy " + policy.number() + " changed in the meantime: read it again before retrying."));
        }
    }

    /** Pouvoir de résilier de la délégation, pour un motif de l'assureur : 403 sinon. */
    void requireCancelPower(Actor actor, Policy policy, LocalizedMessage reason) {
        PermissionDecision decision = permissions.check(TenantContext.require(), actor.username(), actor.roles(),
                PermissionAction.CANCEL, policy.productCode(), null, today());
        if (decision.allowed()) {
            return;
        }
        throw new BusinessException(
                decision.source() == PermissionDecision.DecisionSource.ROLE
                        ? ErrorCode.ACCESS_DENIED
                        : ErrorCode.DELEGATION_EXCEEDED,
                LocalizedMessage.of(
                        "Le motif « " + reason.in("fr") + " » relève de l'assureur et demande le pouvoir de résilier : "
                                + decision.reason().in("fr"),
                        "Reason \"" + reason.in("en") + "\" is the insurer's and needs the power to cancel: "
                                + decision.reason().in("en")));
    }

    /**
     * Numérote la transaction, rend son avenant dans la langue préférée du client, à la marque du locataire, puis
     * l'enregistre avec la frise qu'elle laisse.
     */
    Recorded record(Actor actor, Policy policy, PolicyTransactionType type, LocalDate effectiveOn, String reason,
            String note, BigDecimal refund, LocalDate endsOn, List<Segment> next, Instant now,
            PolicyEndorsement amendment, Offer offer) {
        String language = parties.find(actor, policy.partyId()).preferredLanguage();
        String brand = branding.current().displayName();
        PolicyTransaction transaction = new PolicyTransaction(null, policy.id(), ledger.nextSequence(policy.id()), type,
                effectiveOn, now, actor.username(), reason, note, refund, refund == null ? null : policy.currency(),
                endsOn, null, null);
        StoredDocument endorsement = documents.generate(OBJECT_TYPE, policy.id(), PolicyDocuments.ENDORSEMENT,
                PolicyDocuments.endorsementFileName(policy, transaction.sequence(), language),
                PolicyDocuments.endorsement(brand, language, policy, transaction, amendment, offer), now,
                actor.username());
        PolicyTransaction recorded = ledger.record(policy, transaction.withDocument(endorsement.id()), next);
        return new Recorded(recorded, endorsement, language, brand);
    }

    /** Détail du journal d'une transaction : numéro, effet, motif, note, terme et empreinte de l'avenant. */
    static Map<String, Object> details(Recorded recorded) {
        PolicyTransaction transaction = recorded.transaction();
        Map<String, Object> details = new LinkedHashMap<>();
        details.put("transaction", transaction.sequence());
        details.put("effectiveOn", transaction.effectiveOn().toString());
        if (transaction.reason() != null) {
            details.put("reason", transaction.reason());
        }
        if (transaction.note() != null) {
            details.put("note", transaction.note());
        }
        details.put("endsOn", transaction.endsOn().toString());
        details.put("endorsement", recorded.endorsement().sha256());
        return details;
    }

    static void requireReason(Object reason) {
        if (reason == null) {
            throw new BusinessException(ErrorCode.VALIDATION_FAILED,
                    LocalizedMessage.of("Le motif est obligatoire.", "A reason is required."),
                    List.of(new FieldViolation("/reason", "REQUIRED",
                            LocalizedMessage.of("Choisissez un motif.", "Choose a reason."))),
                    List.of());
        }
    }

    /** Note facultative, 500 caractères au plus ; vide → absente. */
    static String note(String note) {
        String stripped = note == null ? "" : note.strip();
        if (stripped.length() > NOTE_MAX) {
            throw new BusinessException(ErrorCode.VALIDATION_FAILED,
                    LocalizedMessage.of("La note est trop longue.", "The note is too long."),
                    List.of(new FieldViolation("/note", "TOO_LONG", LocalizedMessage.of(
                            "Note de " + NOTE_MAX + " caractères au plus.",
                            "Note of at most " + NOTE_MAX + " characters."))),
                    List.of());
        }
        return stripped.isEmpty() ? null : stripped;
    }

    static LocalizedMessage reasonLabel(String code) {
        return LocalizedMessage.of(PolicyDocuments.reason(code, "fr"), PolicyDocuments.reason(code, "en"));
    }

    static Instant midnight(LocalDate day) {
        return day.atStartOfDay(ZoneOffset.UTC).toInstant();
    }

    LocalDate today() {
        return LocalDate.now(clock.withZone(ZoneOffset.UTC));
    }

    Instant now() {
        return clock.instant();
    }
}
