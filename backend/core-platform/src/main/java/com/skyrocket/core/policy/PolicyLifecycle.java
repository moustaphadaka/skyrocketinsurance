package com.skyrocket.core.policy;

import static com.skyrocket.core.policy.PolicyService.OBJECT_TYPE;
import static com.skyrocket.core.policy.PolicyService.TENANT_ADMIN;
import static com.skyrocket.core.policy.PolicyService.UNDERWRITER;

import com.skyrocket.core.attestation.Attestation;
import com.skyrocket.core.attestation.AttestationRequest;
import com.skyrocket.core.attestation.Attestations;
import com.skyrocket.core.audit.AuditRecord;
import com.skyrocket.core.audit.AuditTrail;
import com.skyrocket.core.billing.CommissionTermsOfSale;
import com.skyrocket.core.billing.Commissions;
import com.skyrocket.core.billing.Invoice;
import com.skyrocket.core.billing.InvoiceKind;
import com.skyrocket.core.billing.InvoiceSettlement;
import com.skyrocket.core.billing.InvoiceSettlement.Settlement;
import com.skyrocket.core.billing.InvoiceStatus;
import com.skyrocket.core.billing.Invoices;
import com.skyrocket.core.billing.RefundReason;
import com.skyrocket.core.common.security.Actor;
import com.skyrocket.core.document.Documents;
import com.skyrocket.core.document.StoredDocument;
import com.skyrocket.core.org.Branding;
import com.skyrocket.core.party.Party;
import com.skyrocket.core.party.PartyService;
import com.skyrocket.core.policy.PolicyActs.Recorded;
import com.skyrocket.core.policy.PolicyTimeline.Reinstated;
import com.skyrocket.core.policy.PolicyTimeline.Segment;
import com.skyrocket.core.product.Offer;
import com.skyrocket.core.product.ProductOffers;
import com.skyrocket.core.product.SalePrice;
import com.skyrocket.core.product.SaleRequest;
import com.skyrocket.core.quote.Quote;
import com.skyrocket.core.quote.QuoteService;
import com.skyrocket.core.referential.JurisdictionPack;
import com.skyrocket.core.referential.JurisdictionPacks;
import com.skyrocket.kernel.error.BusinessException;
import com.skyrocket.kernel.error.ErrorCode;
import com.skyrocket.kernel.error.FieldViolation;
import com.skyrocket.kernel.error.LocalizedMessage;
import com.skyrocket.kernel.money.RoundingRule;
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
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.LongConsumer;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;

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
    static final String SIMULATE_ANNULMENT = "simulateAnnulment";
    static final String ANNUL = "annul";
    static final String ISSUE_DUPLICATE = "issueDuplicate";
    static final String ENDORSE = "endorsePolicy";
    static final String IMMATRICULATION = "immatriculation";
    private static final Set<String> BLOCKING_RULES = Set.of("EXCLUSION", "REFERRAL");
    private static final String WARNING = "WARNING";
    static final int NOTE_MAX = PolicyActs.NOTE_MAX;

    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("dd/MM/yyyy");

    private final PolicyRepository policies;
    private final PolicyLedger ledger;
    private final PolicyActs acts;
    private final PolicyRenewals renewals;
    private final Attestations attestations;
    private final Documents documents;
    private final PartyService parties;
    private final Branding branding;
    private final ProductOffers offers;
    private final AuditTrail audit;
    private final ApplicationEventPublisher events;
    private final QuoteService quotes;
    private final Invoices invoices;
    private final JurisdictionPacks packs;
    private final Commissions commissions;
    private final Clock clock = Clock.systemUTC();

    PolicyLifecycle(PolicyRepository policies, PolicyLedger ledger, PolicyActs acts, PolicyRenewals renewals,
            Attestations attestations, Documents documents, PartyService parties, Branding branding,
            ProductOffers offers, AuditTrail audit, ApplicationEventPublisher events, QuoteService quotes,
            Invoices invoices, JurisdictionPacks packs, Commissions commissions) {
        this.policies = policies;
        this.ledger = ledger;
        this.acts = acts;
        this.renewals = renewals;
        this.attestations = attestations;
        this.documents = documents;
        this.parties = parties;
        this.branding = branding;
        this.offers = offers;
        this.audit = audit;
        this.events = events;
        this.quotes = quotes;
        this.invoices = invoices;
        this.packs = packs;
        this.commissions = commissions;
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
        requireAfterLastEndorsement(policy, effectiveOn);
        List<Segment> next = PolicyTimeline.cancel(ledger.currentSegments(policyId), effectiveOn);
        Refund refund = refund(policy, effectiveOn, reason);
        Settlement settlement = InvoiceSettlement.onCancellation(
                currentTerms(policy, invoices.forSubject(OBJECT_TYPE, policyId)), effectiveOn, refund.amount(),
                rounding(policy));
        return new CancellationSimulation(effectiveOn, reason, refund, midnight(effectiveOn),
                PolicyTimeline.statusOn(next, effectiveOn, policy.endsOn()), settlement.refund(),
                settlement.toCancel().size());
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
        requireAfterLastEndorsement(policy, effectiveOn);
        if (reason.insurerInitiated()) {
            requireCancelPower(actor, policy, reasonLabel(reason.name()));
        }
        return cancelled(actor, policy, effectiveOn, reason, remark);
    }

    /**
     * Procédure de non-paiement (§5.8, art. 13 du Code CIMA) : résilie le contrat pour non-paiement à la date d'effet,
     * sous l'acteur système, sans If-Match ni pouvoir de résilier, dans la transaction de l'appelant ; même ristourne
     * (nulle), mêmes quittances, avenant, attestations, journal et événement que la résiliation par l'agent.
     */
    Policy cancelForNonPayment(UUID policyId, LocalDate effectiveOn, String invoiceNumber) {
        Policy policy = existing(policyId);
        requireTermDate(policy, effectiveOn);
        requireAfterLastEndorsement(policy, effectiveOn);
        return cancelled(PolicyReceivables.SYSTEM, policy, effectiveOn, CancellationReason.NON_PAYMENT,
                dunningNote(invoiceNumber, "impayée"));
    }

    private Policy cancelled(Actor actor, Policy policy, LocalDate effectiveOn, CancellationReason reason,
            String remark) {
        UUID policyId = policy.id();
        lock(policy);
        Instant now = clock.instant();
        String motive = "Résiliation du contrat " + policy.number() + " à compter du " + DAY.format(effectiveOn) + " ("
                + reasonLabel(reason.name()).in("fr") + ").";
        renewals.withdrawOpen(actor, policy, motive, now);
        List<Segment> next = PolicyTimeline.cancel(ledger.currentSegments(policyId), effectiveOn);
        Refund refund = refund(policy, effectiveOn, reason);
        Settlement settlement = InvoiceSettlement.onCancellation(
                currentTerms(policy, invoices.forSubjectLocked(OBJECT_TYPE, policyId)), effectiveOn, refund.amount(),
                rounding(policy));
        Recorded recorded = record(actor, policy, PolicyTransactionType.CANCELLATION, effectiveOn, reason.name(),
                remark, refund.amount(), policy.endsOn(), next, now);
        attestations.revokeFrom(actor, policyId, midnight(effectiveOn), motive);
        Map<String, Object> details = details(recorded);
        settle(actor, policyId, settlement, RefundReason.CANCELLATION, motive, now, details);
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
     * Annulation simulée : remboursement, annulation immédiate de l'attestation et état du contrat après, sans rien
     * enregistrer. Mêmes refus que l'annulation (rôle, contrat déjà annulé, erreur d'émission après la prise d'effet),
     * sauf le pouvoir de résilier, vérifié à la confirmation.
     */
    @Transactional(readOnly = true)
    public AnnulmentSimulation simulateAnnulment(Actor actor, UUID policyId, AnnulmentReason reason) {
        actor.requireAnyRole(MANAGERS);
        Policy policy = existing(policyId);
        requireReason(reason);
        List<Segment> next = PolicyTimeline.annul(ledger.currentSegments(policyId), start(policy), today(), reason);
        List<Invoice> current = currentTerms(policy, invoices.forSubject(OBJECT_TYPE, policyId));
        Settlement settlement = InvoiceSettlement.onAnnulment(current, reason.refundsPaid());
        return new AnnulmentSimulation(reason, reason.refund(paidTotal(policy, current)), policy.currency(),
                clock.instant(), PolicyTimeline.statusOn(next, start(policy), policy.endsOn()), settlement.refund(),
                settlement.toCancel().size());
    }

    /**
     * Annule le contrat depuis son début (§5.6) : réputé n'avoir jamais produit d'effet. Erreur d'émission avant la
     * prise d'effet, prime TTC remboursée ; nullité pour fausse déclaration intentionnelle, à tout moment, prime
     * acquise à l'assureur et pouvoir de résilier exigé. Transaction {@code ANNULMENT} datée du début, versions nulles,
     * avenant, attestations annulées immédiatement ; journal {@code policy.annulled}. Rend le contrat relu.
     */
    @Transactional
    public Policy annul(Actor actor, UUID policyId, LongConsumer ifMatch, AnnulmentReason reason, String note) {
        actor.requireAnyRole(MANAGERS);
        Policy policy = existing(policyId);
        ifMatch.accept(policy.version());
        requireReason(reason);
        String remark = note(note);
        if (reason.insurerInitiated()) {
            requireCancelPower(actor, policy, reasonLabel(reason.name()));
        }
        lock(policy);
        Instant now = clock.instant();
        String motive = "Annulation du contrat " + policy.number() + " depuis son début ("
                + reasonLabel(reason.name()).in("fr") + ").";
        renewals.withdrawOpen(actor, policy, motive, now);
        LocalDate start = start(policy);
        List<Segment> next = PolicyTimeline.annul(ledger.currentSegments(policyId), start, today(), reason);
        List<Invoice> current = currentTerms(policy, invoices.forSubjectLocked(OBJECT_TYPE, policyId));
        BigDecimal refund = reason.refund(paidTotal(policy, current));
        Settlement settlement = InvoiceSettlement.onAnnulment(current, reason.refundsPaid());
        Recorded recorded = record(actor, policy, PolicyTransactionType.ANNULMENT, start, reason.name(), remark, refund,
                policy.endsOn(), next, now);
        attestations.revokeFrom(actor, policyId, now, motive);
        Map<String, Object> details = details(recorded);
        settle(actor, policyId, settlement, RefundReason.ANNULMENT, motive, now, details);
        details.put("refund", refund.toPlainString());
        details.put("currency", policy.currency());
        audit.record(new AuditRecord("policy.annulled", OBJECT_TYPE, policyId, policy.number(), actor, details));
        events.publishEvent(new PolicyAnnulled(policyId, policy.partyId(), policy.number(), start, reason, refund,
                policy.currency()));
        return existing(policyId);
    }

    /**
     * Duplicata d'un document perdu, volé ou détérioré (§5.6), sans frais ni {@code If-Match} : transaction
     * {@code DUPLICATE} datée d'aujourd'hui, sans effet sur la garantie, dont le document est le duplicata. L'attestation
     * garde son numéro et son QR code ; les conditions particulières sont rendues de nouveau depuis le devis. 409
     * {@code INVALID_STATE_TRANSITION} pour un contrat annulé, ou une attestation annulée ou échue ; journal
     * {@code policy.duplicate_issued}.
     */
    @Transactional
    public PolicyTransaction duplicate(Actor actor, UUID policyId, DuplicateDocument document, DuplicateReason reason,
            String note) {
        actor.requireAnyRole(MANAGERS);
        Policy policy = existing(policyId);
        if (document == null) {
            throw new BusinessException(ErrorCode.VALIDATION_FAILED,
                    LocalizedMessage.of("Le document est obligatoire.", "A document is required."),
                    List.of(new FieldViolation("/document", "REQUIRED",
                            LocalizedMessage.of("Choisissez le document.", "Choose the document."))),
                    List.of());
        }
        requireReason(reason);
        String remark = note(note);
        List<Segment> segments = ledger.currentSegments(policyId);
        if (PolicyTimeline.statusOn(segments, today(), policy.endsOn()) == PolicyStatus.VOID) {
            throw new BusinessException(ErrorCode.INVALID_STATE_TRANSITION, LocalizedMessage.of(
                    "Le contrat " + policy.number() + " est annulé : il est réputé n'avoir jamais existé, aucun"
                            + " duplicata n'en est délivré.",
                    "Policy " + policy.number() + " is void: it is deemed never to have existed, no duplicate can be"
                            + " issued."));
        }
        lock(policy);
        Instant now = clock.instant();
        Party party = parties.find(actor, policy.partyId());
        String language = party.preferredLanguage();
        StoredDocument issued = switch (document) {
            case ATTESTATION -> attestations.duplicate(actor, policyId, language,
                    PolicyDocuments.reason(reason.name(), language), now).document();
            case POLICY_SCHEDULE -> {
                Quote quote = quotes.find(actor, policy.quoteId());
                Offer offer = offers.offer(policy.productCode(), policy.versionNumber());
                yield documents.generate(OBJECT_TYPE, policyId, PolicyDocuments.SCHEDULE_DUPLICATE,
                        PolicyDocuments.scheduleDuplicateFileName(policy, language),
                        PolicyDocuments.scheduleDuplicate(branding.current().displayName(), language, policy, party,
                                quote, offer, now, reason.name()),
                        now, actor.username());
            }
        };
        PolicyTransaction transaction = new PolicyTransaction(null, policyId, ledger.nextSequence(policyId),
                PolicyTransactionType.DUPLICATE, today(), now, actor.username(), reason.name(), remark, null, null,
                policy.endsOn(), issued.id(), document);
        PolicyTransaction recorded = ledger.record(policy, transaction, segments);
        Map<String, Object> details = new LinkedHashMap<>();
        details.put("transaction", recorded.sequence());
        details.put("document", document.name());
        details.put("reason", reason.name());
        if (remark != null) {
            details.put("note", remark);
        }
        details.put("file", issued.sha256());
        audit.record(new AuditRecord("policy.duplicate_issued", OBJECT_TYPE, policyId, policy.number(), actor,
                details));
        return recorded;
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
        requireAfterLastEndorsement(policy, effectiveOn);
        if (reason.insurerInitiated()) {
            requireCancelPower(actor, policy, reasonLabel(reason.name()));
        }
        return suspended(actor, policy, effectiveOn, reason, remark);
    }

    /**
     * Procédure de non-paiement (§5.8, art. 13 du Code CIMA) : suspend la garantie pour prime impayée à la date d'effet,
     * sous l'acteur système, sans If-Match ni pouvoir de résilier, dans la transaction de l'appelant ; mêmes avenant,
     * attestations, journal et événement que la suspension par l'agent.
     */
    Policy suspendForNonPayment(UUID policyId, LocalDate effectiveOn, String invoiceNumber) {
        Policy policy = existing(policyId);
        requireTermDate(policy, effectiveOn);
        requireAfterLastEndorsement(policy, effectiveOn);
        return suspended(PolicyReceivables.SYSTEM, policy, effectiveOn, SuspensionReason.UNPAID_PREMIUM,
                dunningNote(invoiceNumber, "impayée"));
    }

    private Policy suspended(Actor actor, Policy policy, LocalDate effectiveOn, SuspensionReason reason,
            String remark) {
        UUID policyId = policy.id();
        lock(policy);
        List<Segment> next = PolicyTimeline.suspend(ledger.currentSegments(policyId), effectiveOn, policy.endsOn());
        Instant now = clock.instant();
        renewals.withdrawOpen(actor, policy, "Suspension du contrat " + policy.number() + " à compter du "
                + DAY.format(effectiveOn) + " : la proposition de renouvellement est retirée.", now);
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
        return reinstated(actor, policy, effectiveOn, extendTerm, null);
    }

    /**
     * Procédure de non-paiement (§5.8) : remet en vigueur, sans report du terme, le contrat qu'elle a suspendu, une fois
     * l'échéance payée ; sous l'acteur système, sans If-Match, dans la transaction de l'appelant ; même avenant, même
     * nouvelle attestation, même journal et même événement que la remise en vigueur par l'agent.
     */
    Policy reinstateAfterPayment(UUID policyId, LocalDate effectiveOn, String invoiceNumber) {
        Policy policy = existing(policyId);
        requireTermDate(policy, effectiveOn);
        return reinstated(PolicyReceivables.SYSTEM, policy, effectiveOn, false, dunningNote(invoiceNumber, "payée"));
    }

    private Policy reinstated(Actor actor, Policy policy, LocalDate effectiveOn, boolean extendTerm, String remark) {
        UUID policyId = policy.id();
        lock(policy);
        Reinstated reinstated = PolicyTimeline.reinstate(ledger.currentSegments(policyId), effectiveOn,
                policy.endsOn(), extendTerm);
        LocalDate endsOn = reinstated.endsOn();
        if (!endsOn.equals(policy.endsOn())) {
            policies.extendTerm(policyId, endsOn);
        }
        Instant now = clock.instant();
        Recorded recorded = record(actor, policy, PolicyTransactionType.REINSTATEMENT, effectiveOn, null, remark, null,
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

    /**
     * Avenant simulé : réponses changées, prix annuel avant et après, différence de prime au prorata, avertissements et
     * nouvelle attestation, sans rien enregistrer. Mêmes refus que l'avenant (rôle, motif, note, date, ordre des dates,
     * état, changements, règles de souscription).
     */
    @Transactional(readOnly = true)
    public EndorsementSimulation simulateEndorsement(Actor actor, UUID policyId, EndorsementInput input) {
        actor.requireAnyRole(MANAGERS);
        Policy policy = existing(policyId);
        Endorsement endorsement = endorsement(policy, input);
        return new EndorsementSimulation(input.effectiveOn(), input.reason(), endorsement.result().changes(),
                policy.price(), endorsement.price(), endorsement.premium(), endorsement.warnings(),
                endorsement.newAttestation(), policy.plan(), endorsement.result().plan(), policy.options(),
                endorsement.result().options(), endorsement.offer());
    }

    /**
     * Avenants du contrat par transaction, avec l'offre de sa version pour en nommer les questions (sans offre ni
     * avenant pour un contrat jamais modifié). Rôles de lecture des contrats.
     */
    @Transactional(readOnly = true)
    public PolicyEndorsements endorsements(Actor actor, UUID policyId) {
        actor.requireAnyRole(PolicyService.READERS);
        Policy policy = existing(policyId);
        List<PolicyEndorsement> recorded = ledger.endorsements(policyId);
        if (recorded.isEmpty()) {
            return PolicyEndorsements.NONE;
        }
        Map<UUID, PolicyEndorsement> byTransaction = new LinkedHashMap<>();
        recorded.forEach(endorsement -> byTransaction.put(endorsement.transactionId(), endorsement));
        return new PolicyEndorsements(offers.reoffer(policy.productCode(), policy.versionNumber()), byTransaction);
    }

    /**
     * Modifie le contrat par avenant à la date d'effet (§5.6) : transaction {@code ENDORSEMENT} et avenant PDF, risque
     * courant remplacé (formule, garanties, réponses, prix), avant et après gardés, prime complémentaire ou ristourne
     * au prorata, nouvelle attestation si l'immatriculation change ; journal {@code policy.endorsed}. Rend le contrat
     * relu.
     */
    @Transactional
    public Policy endorse(Actor actor, UUID policyId, LongConsumer ifMatch, EndorsementInput input) {
        actor.requireAnyRole(MANAGERS);
        Policy policy = existing(policyId);
        ifMatch.accept(policy.version());
        Endorsement endorsement = endorsement(policy, input);
        lock(policy);
        Instant now = clock.instant();
        LocalDate effectiveOn = input.effectiveOn();
        renewals.withdrawOpen(actor, policy, "Avenant du contrat " + policy.number() + " à compter du "
                + DAY.format(effectiveOn) + " : la proposition de renouvellement est retirée.", now);
        EndorsementChanges.Result result = endorsement.result();
        EndorsementPremium.Lines premium = endorsement.premium();
        PolicyEndorsement draft = new PolicyEndorsement(null, ledger.nextSequence(policyId), input.reason(),
                result.changes(), policy.plan(), result.plan(), policy.options(), result.options(), policy.price(),
                endorsement.price(), premium, null);
        Recorded recorded = record(actor, policy, PolicyTransactionType.ENDORSEMENT, effectiveOn, input.reason().name(),
                endorsement.note(), null, policy.endsOn(), ledger.currentSegments(policyId), now, draft,
                endorsement.offer());
        PolicyTransaction transaction = recorded.transaction();
        policies.replaceRisk(policyId, result.plan(), result.options(), result.inputs(), result.answers(),
                endorsement.price());
        Optional<Invoice> invoice = invoices.issueEndorsement(actor, OBJECT_TYPE, policyId, policy.number(),
                policy.partyId(), transaction.sequence(), policy.currency(),
                new InvoiceSettlement.Lines(premium.netPremium(), BigDecimal.ZERO.setScale(premium.total().scale()),
                        premium.taxes(), premium.rounding(), premium.total()),
                effectiveOn, now);
        invoice.ifPresent(issued -> commissions.record(actor, policyId, new CommissionTermsOfSale(policy.productCode(),
                policy.versionNumber(), endorsement.price(), now.atZone(ZoneOffset.UTC).toLocalDate()), List.of(issued),
                now));
        ledger.recordEndorsement(policy, new PolicyEndorsement(transaction.id(), transaction.sequence(),
                draft.reason(), draft.changes(), draft.planBefore(), draft.planAfter(), draft.optionsBefore(),
                draft.optionsAfter(), draft.priceBefore(), draft.priceAfter(), premium,
                invoice.map(Invoice::id).orElse(null)));
        Map<String, Object> details = details(recorded);
        details.put("changes", result.changes().stream().map(EndorsementChanges.Change::question).toList());
        if (!result.plan().equals(policy.plan())) {
            details.put("plan", result.plan());
        }
        if (!Set.copyOf(result.options()).equals(Set.copyOf(policy.options()))) {
            details.put("options", result.options());
        }
        details.put("totalChange", premium.total().toPlainString());
        details.put("currency", policy.currency());
        invoice.ifPresent(issued -> details.put("invoice", issued.number()));
        if (endorsement.newAttestation()) {
            JsonNode plate = result.answers().get(IMMATRICULATION);
            attestations.revokeFrom(actor, policyId, midnight(effectiveOn), "Avenant n°" + transaction.sequence()
                    + " du contrat " + policy.number() + " à compter du " + DAY.format(effectiveOn)
                    + " : changement d'immatriculation.");
            Attestations.Issued attestation = attestations.issue(actor, new AttestationRequest(policyId,
                    policy.number(), policy.partyName(), plate == null ? null : plate.asString(),
                    endorsement.offer().productName().in(recorded.language()), midnight(effectiveOn),
                    policy.endsOn(), recorded.brand(), recorded.language(), now));
            details.put("attestation", attestation.attestation().number());
        }
        audit.record(new AuditRecord("policy.endorsed", OBJECT_TYPE, policyId, policy.number(), actor, details));
        events.publishEvent(new PolicyEndorsed(policyId, policy.partyId(), policy.number(), effectiveOn,
                premium.total(), policy.currency()));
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
     * Actions de gestion permises maintenant à l'acteur sur le contrat : aucune au courtier, ni sur un contrat annulé.
     * L'annulation (et sa simulation) et le duplicata sinon ; sur un contrat ni résilié ni échu, la résiliation (et sa
     * simulation) en plus, avec la suspension si la garantie court jusqu'au terme, ou la remise en vigueur si elle est
     * suspendue jusqu'au terme. Le pouvoir de résilier des motifs de l'assureur, et l'erreur d'émission passé le début
     * de la garantie, n'y entrent pas : ils sont vérifiés à l'action.
     */
    @Transactional(readOnly = true)
    public Set<String> allowedActions(Actor actor, Policy policy) {
        if (Arrays.stream(MANAGERS).noneMatch(actor::has)) {
            return Set.of();
        }
        List<Segment> segments = ledger.currentSegments(policy.id());
        if (segments.stream().anyMatch(segment -> segment.status() == PolicyStatus.VOID)) {
            return Set.of();
        }
        Set<String> actions = new LinkedHashSet<>();
        boolean cancelled = segments.stream().anyMatch(segment -> segment.status() == PolicyStatus.CANCELLED);
        if (!cancelled && !today().isAfter(policy.endsOn())) {
            actions.addAll(List.of(SIMULATE_CANCELLATION, CANCEL));
            PolicyStatus last = segments.isEmpty() ? PolicyStatus.IN_FORCE : segments.getLast().status();
            actions.add(last == PolicyStatus.SUSPENDED ? REINSTATE : SUSPEND);
            if (PolicyTimeline.statusOn(segments, today(), policy.endsOn()) == PolicyStatus.IN_FORCE) {
                actions.add(ENDORSE);
            }
        }
        actions.addAll(renewals.allowedActions(actor, policy, segments));
        actions.addAll(List.of(SIMULATE_ANNULMENT, ANNUL, ISSUE_DUPLICATE));
        return actions;
    }

    private Recorded record(Actor actor, Policy policy, PolicyTransactionType type, LocalDate effectiveOn,
            String reason, String note, BigDecimal refund, LocalDate endsOn, List<Segment> next, Instant now) {
        return acts.record(actor, policy, type, effectiveOn, reason, note, refund, endsOn, next, now, null, null);
    }

    private Recorded record(Actor actor, Policy policy, PolicyTransactionType type, LocalDate effectiveOn,
            String reason, String note, BigDecimal refund, LocalDate endsOn, List<Segment> next, Instant now,
            PolicyEndorsement amendment, Offer offer) {
        return acts.record(actor, policy, type, effectiveOn, reason, note, refund, endsOn, next, now, amendment, offer);
    }

    private static Map<String, Object> details(Recorded recorded) {
        return PolicyActs.details(recorded);
    }

    /** Avenant préparé et vérifié : offre, changements, prix re-tarifé, prime au prorata, avertissements. */
    private record Endorsement(Offer offer, EndorsementChanges.Result result, SalePrice price,
            EndorsementPremium.Lines premium, List<SalePrice.SaleRule> warnings, String note) {

        boolean newAttestation() {
            return result.changes().stream().anyMatch(change -> IMMATRICULATION.equals(change.question()));
        }
    }

    /**
     * Vérifie l'avenant dans l'ordre (motif, note, date, ordre des dates, état, changements, re-tarification, règles)
     * et calcule la prime au prorata. 409 {@code UNDERWRITING_RULE} si une exclusion ou un renvoi se déclenche.
     */
    private Endorsement endorsement(Policy policy, EndorsementInput input) {
        requireReason(input.reason());
        String remark = note(input.note());
        LocalDate effectiveOn = input.effectiveOn();
        requireEffectiveDate(policy, effectiveOn);
        requireAfterLastEndorsement(policy, effectiveOn);
        PolicyTimeline.requireInForce(ledger.currentSegments(policy.id()), effectiveOn, policy.endsOn());
        Offer offer = offers.reoffer(policy.productCode(), policy.versionNumber());
        EndorsementChanges.Result result = EndorsementChanges.apply(offer, policy.plan(), policy.options(),
                policy.inputs(), policy.answers(), input.plan(), input.options(), input.answers());
        SalePrice price = offers.reprice(policy.productCode(), policy.versionNumber(),
                new SaleRequest(result.plan(), result.options(), result.inputs(), policy.termStartsOn()));
        List<SalePrice.SaleRule> blocking = price.rules().stream()
                .filter(rule -> BLOCKING_RULES.contains(rule.effect()))
                .toList();
        if (!blocking.isEmpty()) {
            throw new BusinessException(ErrorCode.UNDERWRITING_RULE, LocalizedMessage.of(
                    "L'avenant déclenche une règle de souscription : " + String.join(" ; ",
                            blocking.stream().map(rule -> rule.message().fr()).toList()),
                    "The endorsement triggers an underwriting rule: " + String.join("; ",
                            blocking.stream().map(rule -> rule.message().en()).toList())));
        }
        List<SalePrice.SaleRule> warnings = price.rules().stream()
                .filter(rule -> WARNING.equals(rule.effect()))
                .toList();
        EndorsementPremium.Lines premium = EndorsementPremium.prorata(policy.price().invoice(), price.invoice(),
                policy.termStartsOn(), policy.endsOn(), effectiveOn, rounding(policy));
        return new Endorsement(offer, result, price, premium, warnings, remark);
    }

    /**
     * Aucune transaction datée ne prend effet avant le dernier avenant ni le dernier renouvellement : le risque courant
     * vaut à partir de sa date (409 {@code INVALID_STATE_TRANSITION}).
     */
    private void requireAfterLastEndorsement(Policy policy, LocalDate effectiveOn) {
        if (effectiveOn == null) {
            return;
        }
        ledger.transactions(policy.id()).stream()
                .filter(transaction -> transaction.type() == PolicyTransactionType.ENDORSEMENT
                        || transaction.type() == PolicyTransactionType.RENEWAL)
                .max(java.util.Comparator.comparing(PolicyTransaction::effectiveOn))
                .filter(last -> effectiveOn.isBefore(last.effectiveOn()))
                .ifPresent(last -> {
                    boolean renewal = last.type() == PolicyTransactionType.RENEWAL;
                    throw new BusinessException(ErrorCode.INVALID_STATE_TRANSITION, LocalizedMessage.of(
                            "Le contrat " + policy.number() + (renewal ? " est renouvelé" : " est modifié par avenant")
                                    + " à compter du " + DAY.format(last.effectiveOn())
                                    + " : aucune opération ne peut prendre effet avant cette date.",
                            "Policy " + policy.number() + (renewal ? " is renewed" : " is amended by endorsement")
                                    + " from " + DAY.format(last.effectiveOn())
                                    + ": no operation can take effect before that date."));
                });
    }

    private Policy existing(UUID policyId) {
        return acts.existing(policyId);
    }

    private void lock(Policy policy) {
        acts.lock(policy);
    }

    private void requireCancelPower(Actor actor, Policy policy, LocalizedMessage reason) {
        acts.requireCancelPower(actor, policy, reason);
    }

    /**
     * Date d'effet obligatoire, du premier jour possible (aujourd'hui ou le début du terme courant) au dernier couvert.
     */
    private void requireEffectiveDate(Policy policy, LocalDate effectiveOn) {
        LocalDate start = policy.termStartsOn();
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

    /** Date d'effet d'un acte de la procédure de non-paiement : dans le terme courant du contrat. */
    private static void requireTermDate(Policy policy, LocalDate effectiveOn) {
        if (effectiveOn == null || effectiveOn.isBefore(policy.termStartsOn()) || effectiveOn.isAfter(policy.endsOn())) {
            throw new IllegalArgumentException("Date d'effet " + effectiveOn + " hors du terme du contrat "
                    + policy.number());
        }
    }

    /** Note des actes de la procédure de non-paiement : la quittance qui les fonde. */
    private static String dunningNote(String invoiceNumber, String state) {
        return "Procédure de non-paiement — quittance " + invoiceNumber + " " + state;
    }

    private static void requireReason(Object reason) {
        PolicyActs.requireReason(reason);
    }

    private static String note(String note) {
        return PolicyActs.note(note);
    }

    /**
     * Règle les quittances du contrat (§5.8) : échéances annulées, remboursement émis ; le détail du journal en garde le
     * nombre et le numéro du remboursement.
     */
    private void settle(Actor actor, UUID policyId, Settlement settlement, RefundReason reason, String motive,
            Instant now, Map<String, Object> details) {
        invoices.settle(actor, policyId, settlement, reason, motive, now).ifPresent(refund -> {
            details.put("refundInvoice", refund.number());
            commissions.record(actor, policyId, null, List.of(refund), now);
        });
        details.put("cancelledInvoices", settlement.toCancel().size());
    }

    /** Arrondi des quittances du pack du prix figé ; aucun si le prix n'a pas de pack ou si celui-ci n'en impose pas. */
    private RoundingRule rounding(Policy policy) {
        var pack = policy.price().pack();
        return pack == null ? null : packs.find(pack.jurisdiction(), pack.version())
                .map(JurisdictionPack::invoiceRounding)
                .orElse(null);
    }

    /**
     * Quittances du contrat jusqu'à son terme courant : les échéances d'un terme proposé (non accepté) ne se règlent pas
     * avec lui, elles s'annulent avec la proposition.
     */
    private static List<Invoice> currentTerms(Policy policy, List<Invoice> all) {
        return all.stream().filter(invoice -> invoice.term() == null || invoice.term() <= policy.term()).toList();
    }

    /** Prime TTC payée du contrat : le total de ses quittances de prime payées. */
    private static BigDecimal paidTotal(Policy policy, List<Invoice> invoices) {
        return invoices.stream()
                .filter(invoice -> invoice.kind() == InvoiceKind.PREMIUM && invoice.status() == InvoiceStatus.PAID)
                .map(Invoice::total)
                .reduce(BigDecimal::add)
                .orElse(BigDecimal.ZERO.setScale(policy.total().scale()));
    }

    private static Refund refund(Policy policy, LocalDate effectiveOn, CancellationReason reason) {
        return Refund.cancellation(policy.price().netPremium(), policy.currency(), policy.termStartsOn(),
                policy.endsOn(), effectiveOn, reason);
    }

    private static LocalizedMessage reasonLabel(String code) {
        return PolicyActs.reasonLabel(code);
    }

    private static LocalDate start(Policy policy) {
        return policy.startsAt().atZone(ZoneOffset.UTC).toLocalDate();
    }

    private static Instant midnight(LocalDate day) {
        return PolicyActs.midnight(day);
    }

    private LocalDate today() {
        return LocalDate.now(clock.withZone(ZoneOffset.UTC));
    }
}
