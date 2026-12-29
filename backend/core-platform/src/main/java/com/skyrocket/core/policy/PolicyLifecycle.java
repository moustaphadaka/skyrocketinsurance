package com.skyrocket.core.policy;

import static com.skyrocket.core.policy.PolicyService.OBJECT_TYPE;
import static com.skyrocket.core.policy.PolicyService.TENANT_ADMIN;
import static com.skyrocket.core.policy.PolicyService.UNDERWRITER;

import com.skyrocket.core.attestation.Attestation;
import com.skyrocket.core.attestation.AttestationRequest;
import com.skyrocket.core.attestation.Attestations;
import com.skyrocket.core.audit.AuditRecord;
import com.skyrocket.core.audit.AuditTrail;
import com.skyrocket.core.common.security.Actor;
import com.skyrocket.core.common.tenancy.TenantContext;
import com.skyrocket.core.document.Documents;
import com.skyrocket.core.document.StoredDocument;
import com.skyrocket.core.org.Branding;
import com.skyrocket.core.org.PermissionAction;
import com.skyrocket.core.org.PermissionDecision;
import com.skyrocket.core.org.PermissionService;
import com.skyrocket.core.party.PartyService;
import com.skyrocket.core.policy.PolicyTimeline.Reinstated;
import com.skyrocket.core.policy.PolicyTimeline.Segment;
import com.skyrocket.core.product.ProductOffers;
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
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.LongConsumer;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Gestion du contrat émis (§5.6, §10, ADR-0006) : résiliation (simulée puis confirmée), suspension et remise en vigueur.
 * Chaque action est une transaction immuable du contrat, avec ses versions bi-temporelles, son avenant PDF, l'annulation
 * ou la délivrance de l'attestation, une entrée du journal d'audit et un événement. Agent souscripteur ou
 * administrateur ; un motif de l'assureur demande en outre le pouvoir de résilier de la délégation (403
 * {@code DELEGATION_EXCEEDED} sinon). La date d'effet va d'aujourd'hui (ou du début de la garantie) au dernier jour
 * couvert ; l'effet est à minuit UTC.
 */
@Service
public class PolicyLifecycle {

    static final String[] MANAGERS = {UNDERWRITER, TENANT_ADMIN};
    static final String SIMULATE_CANCELLATION = "simulateCancellation";
    static final String CANCEL = "cancel";
    static final String SUSPEND = "suspend";
    static final String REINSTATE = "reinstate";
    static final int NOTE_MAX = 500;

    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("dd/MM/yyyy");

    private final PolicyRepository policies;
    private final PolicyLedger ledger;
    private final PermissionService permissions;
    private final Attestations attestations;
    private final Documents documents;
    private final PartyService parties;
    private final Branding branding;
    private final ProductOffers offers;
    private final AuditTrail audit;
    private final ApplicationEventPublisher events;
    private final Clock clock = Clock.systemUTC();

    PolicyLifecycle(PolicyRepository policies, PolicyLedger ledger, PermissionService permissions,
            Attestations attestations, Documents documents, PartyService parties, Branding branding,
            ProductOffers offers, AuditTrail audit, ApplicationEventPublisher events) {
        this.policies = policies;
        this.ledger = ledger;
        this.permissions = permissions;
        this.attestations = attestations;
        this.documents = documents;
        this.parties = parties;
        this.branding = branding;
        this.offers = offers;
        this.audit = audit;
        this.events = events;
    }

    /**
     * Résiliation simulée : ristourne, annulation de l'attestation et état du contrat après la résiliation, sans rien
     * enregistrer. Mêmes refus que la résiliation (rôle, date, transition), sauf le pouvoir de résilier, vérifié à la
     * confirmation.
     */
    @Transactional(readOnly = true)
    public CancellationSimulation simulateCancellation(Actor actor, UUID policyId, LocalDate effectiveOn,
            CancellationReason reason) {
        actor.requireAnyRole(MANAGERS);
        Policy policy = existing(policyId);
        requireReason(reason);
        requireEffectiveDate(policy, effectiveOn);
        List<Segment> next = PolicyTimeline.cancel(ledger.currentSegments(policyId), effectiveOn);
        return new CancellationSimulation(effectiveOn, reason, refund(policy, effectiveOn, reason),
                midnight(effectiveOn), PolicyTimeline.statusOn(next, effectiveOn, policy.endsOn()));
    }

    /**
     * Résilie le contrat à la date d'effet : transaction {@code CANCELLATION} avec la ristourne au prorata (nulle pour
     * le non-paiement), versions, avenant, attestations annulées à minuit UTC de la date d'effet ; journal
     * {@code policy.cancelled}. Rend le contrat relu.
     */
    @Transactional
    public Policy cancel(Actor actor, UUID policyId, LongConsumer ifMatch, LocalDate effectiveOn,
            CancellationReason reason, String note) {
        actor.requireAnyRole(MANAGERS);
        Policy policy = existing(policyId);
        ifMatch.accept(policy.version());
        requireReason(reason);
        String remark = note(note);
        requireEffectiveDate(policy, effectiveOn);
        if (reason.insurerInitiated()) {
            requireCancelPower(actor, policy, reasonLabel(reason.name()));
        }
        lock(policy);
        List<Segment> next = PolicyTimeline.cancel(ledger.currentSegments(policyId), effectiveOn);
        Refund refund = refund(policy, effectiveOn, reason);
        Instant now = clock.instant();
        Recorded recorded = record(actor, policy, PolicyTransactionType.CANCELLATION, effectiveOn, reason.name(),
                remark, refund.amount(), policy.endsOn(), next, now);
        attestations.revokeFrom(actor, policyId, midnight(effectiveOn), "Résiliation du contrat " + policy.number()
                + " à compter du " + DAY.format(effectiveOn) + " (" + reasonLabel(reason.name()).in("fr") + ").");
        Map<String, Object> details = details(recorded);
        details.put("refund", refund.amount().toPlainString());
        details.put("currency", refund.currency());
        details.put("unexpiredDays", refund.unexpiredDays());
        details.put("termDays", refund.termDays());
        audit.record(new AuditRecord("policy.cancelled", OBJECT_TYPE, policyId, policy.number(), actor, details));
        events.publishEvent(new PolicyCancelled(policyId, policy.partyId(), policy.number(), effectiveOn, reason,
                refund.amount(), refund.currency()));
        return existing(policyId);
    }

    /**
     * Suspend la garantie à la date d'effet, jusqu'à la remise en vigueur : transaction {@code SUSPENSION}, versions,
     * avenant, attestations annulées à minuit UTC de la date d'effet ; journal {@code policy.suspended}.
     */
    @Transactional
    public Policy suspend(Actor actor, UUID policyId, LongConsumer ifMatch, LocalDate effectiveOn,
            SuspensionReason reason, String note) {
        actor.requireAnyRole(MANAGERS);
        Policy policy = existing(policyId);
        ifMatch.accept(policy.version());
        requireReason(reason);
        String remark = note(note);
        requireEffectiveDate(policy, effectiveOn);
        if (reason.insurerInitiated()) {
            requireCancelPower(actor, policy, reasonLabel(reason.name()));
        }
        lock(policy);
        List<Segment> next = PolicyTimeline.suspend(ledger.currentSegments(policyId), effectiveOn, policy.endsOn());
        Instant now = clock.instant();
        Recorded recorded = record(actor, policy, PolicyTransactionType.SUSPENSION, effectiveOn, reason.name(), remark,
                null, policy.endsOn(), next, now);
        attestations.revokeFrom(actor, policyId, midnight(effectiveOn), "Suspension du contrat " + policy.number()
                + " à compter du " + DAY.format(effectiveOn) + " (" + reasonLabel(reason.name()).in("fr") + ").");
        audit.record(new AuditRecord("policy.suspended", OBJECT_TYPE, policyId, policy.number(), actor,
                details(recorded)));
        events.publishEvent(new PolicySuspended(policyId, policy.partyId(), policy.number(), effectiveOn, reason));
        return existing(policyId);
    }

    /**
     * Remet en vigueur le contrat suspendu à la date d'effet, avec ou sans report du terme d'autant de jours que la
     * suspension a duré : transaction {@code REINSTATEMENT}, versions, avenant, nouvelle attestation de la date d'effet
     * au terme ; journal {@code policy.reinstated}.
     */
    @Transactional
    public Policy reinstate(Actor actor, UUID policyId, LongConsumer ifMatch, LocalDate effectiveOn,
            boolean extendTerm) {
        actor.requireAnyRole(MANAGERS);
        Policy policy = existing(policyId);
        ifMatch.accept(policy.version());
        requireEffectiveDate(policy, effectiveOn);
        lock(policy);
        Reinstated reinstated = PolicyTimeline.reinstate(ledger.currentSegments(policyId), effectiveOn,
                policy.endsOn(), extendTerm);
        LocalDate endsOn = reinstated.endsOn();
        if (!endsOn.equals(policy.endsOn())) {
            policies.extendTerm(policyId, endsOn);
        }
        Instant now = clock.instant();
        Recorded recorded = record(actor, policy, PolicyTransactionType.REINSTATEMENT, effectiveOn, null, null, null,
                endsOn, reinstated.segments(), now);
        String plate = attestations.forPolicy(actor, policyId).map(Attestation::plate).orElse(null);
        Attestations.Issued attestation = attestations.issue(actor, new AttestationRequest(policyId, policy.number(),
                policy.partyName(), plate, offers.offer(policy.productCode(), policy.versionNumber()).productName()
                        .in(recorded.language()), midnight(effectiveOn), endsOn, recorded.brand(), recorded.language(),
                now));
        Map<String, Object> details = details(recorded);
        details.put("extendTerm", extendTerm);
        details.put("previousEndsOn", policy.endsOn().toString());
        details.put("attestation", attestation.attestation().number());
        audit.record(new AuditRecord("policy.reinstated", OBJECT_TYPE, policyId, policy.number(), actor, details));
        events.publishEvent(new PolicyReinstated(policyId, policy.partyId(), policy.number(), effectiveOn, endsOn,
                attestations.verificationUrl(attestation.attestation())));
        return existing(policyId);
    }

    /** Page des transactions du contrat, dans l'ordre : rôles de lecture des contrats. */
    @Transactional(readOnly = true)
    public List<PolicyTransaction> transactions(Actor actor, UUID policyId, Integer after, int limit) {
        actor.requireAnyRole(PolicyService.READERS);
        existing(policyId);
        return ledger.transactions(policyId, after, limit);
    }

    /**
     * Couverture au jour {@code on} (aujourd'hui si nul), telle que connue à l'instant {@code asOf} (maintenant si nul) :
     * versions enregistrées alors, et dernier jour couvert laissé par la dernière transaction connue. 400 pour un
     * instant antérieur à l'émission. Rôles de lecture des contrats.
     */
    @Transactional(readOnly = true)
    public PolicyCoverage coverage(Actor actor, UUID policyId, LocalDate on, Instant asOf) {
        actor.requireAnyRole(PolicyService.READERS);
        Policy policy = existing(policyId);
        LocalDate day = on == null ? today() : on;
        Instant known = asOf == null ? clock.instant() : asOf;
        PolicyTransaction last = null;
        for (PolicyTransaction transaction : ledger.transactions(policyId)) {
            if (!transaction.recordedAt().isAfter(known)) {
                last = transaction;
            }
        }
        if (last == null) {
            throw new BusinessException(ErrorCode.VALIDATION_FAILED,
                    LocalizedMessage.of("Le contrat " + policy.number() + " n'était pas encore émis à cet instant.",
                            "Policy " + policy.number() + " was not issued yet at that moment."),
                    List.of(new FieldViolation("/asOf", "OUT_OF_RANGE", LocalizedMessage.of(
                            "Instant postérieur à l'émission du contrat (" + policy.issuedAt() + ").",
                            "A moment after the policy was issued (" + policy.issuedAt() + ")."))),
                    List.of());
        }
        List<Segment> segments = ledger.segmentsAsOf(policyId, known);
        return new PolicyCoverage(day, known, PolicyTimeline.statusOn(segments, day, last.endsOn()), last.endsOn(),
                segments);
    }

    /**
     * Actions de gestion permises maintenant à l'acteur sur le contrat : aucune au courtier, ni sur un contrat résilié
     * ou échu ; la résiliation (et sa simulation) sinon, avec la suspension si la garantie court jusqu'au terme, ou la
     * remise en vigueur si elle est suspendue jusqu'au terme. Le pouvoir de résilier des motifs de l'assureur n'y entre
     * pas : il est vérifié à l'action.
     */
    @Transactional(readOnly = true)
    public Set<String> allowedActions(Actor actor, Policy policy) {
        if (Arrays.stream(MANAGERS).noneMatch(actor::has) || today().isAfter(policy.endsOn())) {
            return Set.of();
        }
        List<Segment> segments = ledger.currentSegments(policy.id());
        if (segments.stream().anyMatch(segment -> segment.status() == PolicyStatus.CANCELLED)) {
            return Set.of();
        }
        Set<String> actions = new LinkedHashSet<>(List.of(SIMULATE_CANCELLATION, CANCEL));
        PolicyStatus last = segments.isEmpty() ? PolicyStatus.IN_FORCE : segments.getLast().status();
        actions.add(last == PolicyStatus.SUSPENDED ? REINSTATE : SUSPEND);
        return actions;
    }

    /** Transaction enregistrée, son avenant, et la langue et la marque dans lesquelles il est rendu. */
    private record Recorded(PolicyTransaction transaction, StoredDocument endorsement, String language, String brand) {}

    /**
     * Numérote la transaction, rend son avenant dans la langue préférée du client, à la marque du locataire, puis
     * l'enregistre avec la frise qu'elle laisse.
     */
    private Recorded record(Actor actor, Policy policy, PolicyTransactionType type, LocalDate effectiveOn,
            String reason, String note, BigDecimal refund, LocalDate endsOn, List<Segment> next, Instant now) {
        String language = parties.find(actor, policy.partyId()).preferredLanguage();
        String brand = branding.current().displayName();
        PolicyTransaction transaction = new PolicyTransaction(null, policy.id(), ledger.nextSequence(policy.id()), type,
                effectiveOn, now, actor.username(), reason, note, refund, refund == null ? null : policy.currency(),
                endsOn, null, null);
        StoredDocument endorsement = documents.generate(OBJECT_TYPE, policy.id(), PolicyDocuments.ENDORSEMENT,
                PolicyDocuments.endorsementFileName(policy, transaction.sequence(), language),
                PolicyDocuments.endorsement(brand, language, policy, transaction), now, actor.username());
        PolicyTransaction recorded = ledger.record(policy, transaction.withDocument(endorsement.id()), next);
        return new Recorded(recorded, endorsement, language, brand);
    }

    private static Map<String, Object> details(Recorded recorded) {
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

    private Policy existing(UUID policyId) {
        TenantContext.require();
        return policies.find(policyId).orElseThrow(() -> new BusinessException(ErrorCode.RESOURCE_NOT_FOUND,
                LocalizedMessage.of("Aucun contrat " + policyId + " dans votre locataire.",
                        "No policy " + policyId + " in your tenant.")));
    }

    /**
     * Verrouille l'en-tête du contrat en incrémentant sa version lue : de deux transactions concurrentes, la seconde
     * attend la première puis est refusée (412 {@code PRECONDITION_FAILED}).
     */
    private void lock(Policy policy) {
        if (!policies.touch(policy.id(), policy.version())) {
            throw new BusinessException(ErrorCode.PRECONDITION_FAILED, LocalizedMessage.of(
                    "Le contrat " + policy.number() + " a changé entre-temps : relisez-le avant de recommencer.",
                    "Policy " + policy.number() + " changed in the meantime: read it again before retrying."));
        }
    }

    /** Pouvoir de résilier de la délégation, pour un motif de l'assureur : 403 sinon. */
    private void requireCancelPower(Actor actor, Policy policy, LocalizedMessage reason) {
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

    /** Date d'effet obligatoire, du premier jour possible (aujourd'hui ou le début de la garantie) au dernier couvert. */
    private void requireEffectiveDate(Policy policy, LocalDate effectiveOn) {
        LocalDate start = policy.startsAt().atZone(ZoneOffset.UTC).toLocalDate();
        LocalDate first = today().isAfter(start) ? today() : start;
        if (effectiveOn != null && !effectiveOn.isBefore(first) && !effectiveOn.isAfter(policy.endsOn())) {
            return;
        }
        LocalizedMessage range = LocalizedMessage.of(
                "Date d'effet du " + DAY.format(first) + " au " + DAY.format(policy.endsOn()) + ", dernier jour couvert.",
                "Effective date from " + DAY.format(first) + " to " + DAY.format(policy.endsOn())
                        + ", the last day covered.");
        throw new BusinessException(ErrorCode.VALIDATION_FAILED,
                LocalizedMessage.of("La date d'effet est hors de la période possible du contrat " + policy.number() + ".",
                        "The effective date is outside the possible period of policy " + policy.number() + "."),
                List.of(new FieldViolation("/effectiveOn", effectiveOn == null ? "REQUIRED" : "OUT_OF_RANGE", range)),
                List.of());
    }

    private static void requireReason(Object reason) {
        if (reason == null) {
            throw new BusinessException(ErrorCode.VALIDATION_FAILED,
                    LocalizedMessage.of("Le motif est obligatoire.", "A reason is required."),
                    List.of(new FieldViolation("/reason", "REQUIRED",
                            LocalizedMessage.of("Choisissez un motif.", "Choose a reason."))),
                    List.of());
        }
    }

    /** Note facultative, 500 caractères au plus ; vide → absente. */
    private static String note(String note) {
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

    private static Refund refund(Policy policy, LocalDate effectiveOn, CancellationReason reason) {
        return Refund.cancellation(policy.price().netPremium(), policy.currency(),
                policy.startsAt().atZone(ZoneOffset.UTC).toLocalDate(), policy.endsOn(), effectiveOn, reason);
    }

    private static LocalizedMessage reasonLabel(String code) {
        return LocalizedMessage.of(PolicyDocuments.reason(code, "fr"), PolicyDocuments.reason(code, "en"));
    }

    private static Instant midnight(LocalDate day) {
        return day.atStartOfDay(ZoneOffset.UTC).toInstant();
    }

    private LocalDate today() {
        return LocalDate.now(clock.withZone(ZoneOffset.UTC));
    }
}
