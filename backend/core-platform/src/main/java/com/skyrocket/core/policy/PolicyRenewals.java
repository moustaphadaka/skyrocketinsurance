package com.skyrocket.core.policy;

import static com.skyrocket.core.policy.PolicyActs.DAY;
import static com.skyrocket.core.policy.PolicyService.OBJECT_TYPE;

import com.skyrocket.core.audit.AuditRecord;
import com.skyrocket.core.audit.AuditTrail;
import com.skyrocket.core.billing.Invoice;
import com.skyrocket.core.billing.Invoices;
import com.skyrocket.core.common.security.Actor;
import com.skyrocket.core.policy.PolicyActs.Recorded;
import com.skyrocket.core.policy.PolicyTimeline.Segment;
import com.skyrocket.core.product.Offer;
import com.skyrocket.core.product.ProductOffers;
import com.skyrocket.core.product.SalePrice;
import com.skyrocket.core.product.SaleRequest;
import com.skyrocket.kernel.error.BusinessException;
import com.skyrocket.kernel.error.ErrorCode;
import com.skyrocket.kernel.error.LocalizedMessage;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.LongConsumer;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Renouvellement du contrat (§5.7) : simulation, proposition du terme suivant et non-renouvellement. La proposition
 * reprend le risque du contrat sur sa version de renouvellement (la sienne tant qu'elle est en vente), n'en laisse changer
 * que les conditions de vente, le re-tarifie à la date du nouveau terme et en émet les échéances, sans paiement ; elle se
 * prépare dans la fenêtre de préavis (du terme moins {@code skyrocket.renewals.notice-days} jours au terme), sur un contrat
 * en vigueur à son terme. Un avenant, une suspension, une résiliation ou une annulation retire la proposition ouverte.
 * Agent souscripteur ou administrateur ; la décision de l'assureur de ne pas renouveler demande le pouvoir de résilier.
 */
@Service
public class PolicyRenewals {

    static final String PREPARE = "preparePolicyRenewal";
    static final String DECLINE = "declinePolicyRenewal";
    private static final Set<String> BLOCKING_RULES = Set.of("EXCLUSION", "REFERRAL");
    private static final String WARNING = "WARNING";

    private final PolicyActs acts;
    private final PolicyLedger ledger;
    private final RenewalRepository renewals;
    private final ProductOffers offers;
    private final Invoices invoices;
    private final AuditTrail audit;
    private final RenewalProperties properties;

    PolicyRenewals(PolicyActs acts, PolicyLedger ledger, RenewalRepository renewals, ProductOffers offers,
            Invoices invoices, AuditTrail audit, RenewalProperties properties) {
        this.acts = acts;
        this.ledger = ledger;
        this.renewals = renewals;
        this.offers = offers;
        this.invoices = invoices;
        this.audit = audit;
        this.properties = properties;
    }

    /** Renouvellement préparé et vérifié : terme, mode, période, version, offre, conditions, prix, avertissements. */
    private record Proposed(int term, RenewalMode mode, RenewalTerms.Period period, String version, Offer offer,
            RenewalChanges.Result result, SalePrice price, List<SalePrice.SaleRule> warnings) {}

    /**
     * Renouvellement simulé : période et mode du terme suivant, version de renouvellement, prix re-tarifé et conditions
     * revues, sans rien enregistrer. Mêmes refus que la proposition, sauf {@code If-Match}.
     */
    @Transactional(readOnly = true)
    public RenewalSimulation simulate(Actor actor, UUID policyId, RenewalInput input) {
        actor.requireAnyRole(PolicyLifecycle.MANAGERS);
        Policy policy = acts.existing(policyId);
        PolicyActs.note(input.note());
        Proposed proposed = propose(policy, input);
        return new RenewalSimulation(proposed.term(), proposed.mode(), proposed.period().startsOn(),
                proposed.period().endsOn(), policy.versionNumber(), proposed.version(), policy.price(),
                proposed.price(), proposed.result().changes(), proposed.warnings(), proposed.offer());
    }

    /**
     * Propose le renouvellement : la proposition ouverte est remplacée (ses échéances annulées), les échéances du terme
     * suivant émises sans paiement ; journal {@code policy.renewal.prepared}. Le contrat ne change pas avant le
     * paiement de la première échéance (ou le terme, en tacite reconduction).
     *
     * @throws BusinessException 409 {@code INVALID_STATE_TRANSITION} (contrat pas en vigueur à son terme, hors de la
     *     fenêtre, déjà refusé ou renouvelé), 409 {@code PRODUCT_NOT_SELLABLE} (aucune version en vente, formule ou
     *     garantie retirée), 409 {@code UNDERWRITING_RULE}, 400 {@code VALIDATION_FAILED} (conditions revues)
     */
    @Transactional
    public PolicyRenewal prepare(Actor actor, UUID policyId, LongConsumer ifMatch, RenewalInput input) {
        actor.requireAnyRole(PolicyLifecycle.MANAGERS);
        Policy policy = acts.existing(policyId);
        ifMatch.accept(policy.version());
        String note = PolicyActs.note(input.note());
        Proposed proposed = propose(policy, input);
        acts.lock(policy);
        Instant now = acts.now();
        Optional<PolicyRenewal> replaced = renewals.open(policyId);
        replaced.ifPresent(open -> close(actor, policy, open, RenewalState.WITHDRAWN,
                "Proposition de renouvellement revue.", now, null));
        RenewalTerms.Period period = proposed.period();
        List<Invoice> issued = invoices.issueTerm(actor, OBJECT_TYPE, policyId, policy.number(), policy.partyId(),
                proposed.term(), proposed.price(), period.startsOn(), now);
        PolicyRenewal stored = renewals.insert(new PolicyRenewal(null, policyId, proposed.term(),
                RenewalState.PROPOSED, proposed.mode(), period.startsOn(), period.endsOn(), proposed.version(),
                policy.plan(), policy.options(), proposed.result().inputs(), proposed.result().answers(),
                proposed.result().changes(), proposed.price(), note, now, actor.username(), null, null, null));
        Map<String, Object> details = new LinkedHashMap<>();
        details.put("term", stored.term());
        details.put("mode", stored.mode().name());
        details.put("startsOn", stored.startsOn().toString());
        details.put("endsOn", stored.endsOn().toString());
        details.put("version", stored.versionNumber());
        details.put("changes", stored.changes().stream().map(EndorsementChanges.Change::question).toList());
        details.put("total", stored.total().toPlainString());
        details.put("currency", stored.currency());
        details.put("invoices", issued.stream().map(Invoice::number).toList());
        if (note != null) {
            details.put("note", note);
        }
        replaced.ifPresent(open -> details.put("replaces", open.id().toString()));
        audit.record(new AuditRecord("policy.renewal.prepared", OBJECT_TYPE, policyId, policy.number(), actor,
                details));
        return stored;
    }

    /**
     * Proposition du terme suivant du contrat, quel que soit son état (ouverte, refusée, expirée ou retirée) ; aucune
     * avant la première préparation. Rôles de lecture des contrats.
     */
    @Transactional(readOnly = true)
    public Optional<PolicyRenewal> current(Actor actor, UUID policyId) {
        actor.requireAnyRole(PolicyService.READERS);
        Policy policy = acts.existing(policyId);
        return renewals.latest(policyId).filter(renewal -> renewal.term() == policy.term() + 1);
    }

    /**
     * Ne renouvelle pas le contrat (§5.7) : transaction {@code NON_RENEWAL} datée du lendemain du terme, sans effet sur
     * la garantie en cours, avec son avis PDF ; la proposition ouverte est refusée et ses échéances annulées ; journal
     * {@code policy.renewal.declined}. Possible jusqu'au terme ; la décision de l'assureur demande le pouvoir de
     * résilier (403 {@code DELEGATION_EXCEEDED}). Rend le contrat relu.
     */
    @Transactional
    public Policy decline(Actor actor, UUID policyId, LongConsumer ifMatch, NonRenewalInput input) {
        actor.requireAnyRole(PolicyLifecycle.MANAGERS);
        Policy policy = acts.existing(policyId);
        ifMatch.accept(policy.version());
        PolicyActs.requireReason(input.reason());
        String note = PolicyActs.note(input.note());
        List<Segment> segments = ledger.currentSegments(policyId);
        requireRunning(policy, segments);
        requireUndecided(policy);
        if (input.reason().insurer()) {
            acts.requireCancelPower(actor, policy, PolicyActs.reasonLabel(input.reason().name()));
        }
        acts.lock(policy);
        Instant now = acts.now();
        LocalDate expiry = policy.endsOn().plusDays(1);
        Recorded recorded = acts.record(actor, policy, PolicyTransactionType.NON_RENEWAL, expiry,
                input.reason().name(), note, null, policy.endsOn(), segments, now, null, null);
        Map<String, Object> details = PolicyActs.details(recorded);
        renewals.open(policyId).ifPresent(open -> {
            List<Invoice> cancelled = close(actor, policy, open, RenewalState.DECLINED, "Non-renouvellement du contrat "
                    + policy.number() + " : la proposition du terme du " + DAY.format(open.startsOn())
                    + " est refusée.", now, recorded.transaction().id());
            details.put("renewal", open.id().toString());
            details.put("cancelledInvoices", cancelled.size());
        });
        audit.record(new AuditRecord("policy.renewal.declined", OBJECT_TYPE, policyId, policy.number(), actor,
                details));
        return acts.existing(policyId);
    }

    /**
     * Retire la proposition ouverte du contrat, s'il y en a une, et en annule les échéances : un acte de gestion
     * (avenant, suspension, résiliation, annulation) change le risque ou la garantie sur lesquels elle portait ; journal
     * {@code policy.renewal.withdrawn}.
     */
    void withdrawOpen(Actor actor, Policy policy, String reason, Instant at) {
        renewals.open(policy.id()).ifPresent(open -> close(actor, policy, open, RenewalState.WITHDRAWN, reason, at,
                null));
    }

    /**
     * Actions de renouvellement permises maintenant à l'acteur : aucune au courtier, ni sur un contrat annulé, résilié,
     * échu, refusé ou déjà renouvelé pour le terme suivant ; sinon le non-renouvellement, et la proposition dans la
     * fenêtre de préavis d'un contrat en vigueur à son terme.
     */
    Set<String> allowedActions(Actor actor, Policy policy, List<Segment> segments) {
        if (Arrays.stream(PolicyLifecycle.MANAGERS).noneMatch(actor::has) || !running(policy, segments)
                || declined(policy).isPresent() || renewals.accepted(policy.id(), policy.term() + 1).isPresent()) {
            return Set.of();
        }
        Set<String> actions = new LinkedHashSet<>();
        if (inForceAtTerm(policy, segments) && window(policy).contains(acts.today())) {
            actions.add(PREPARE);
        }
        actions.add(DECLINE);
        return actions;
    }

    /** Ferme la proposition ouverte dans l'état donné et annule ses échéances non payées ; rend celles annulées. */
    private List<Invoice> close(Actor actor, Policy policy, PolicyRenewal open, RenewalState state, String motive,
            Instant at, UUID transactionId) {
        if (!renewals.close(open.id(), state, at, actor.username(), transactionId)) {
            return List.of();
        }
        List<Invoice> cancelled = invoices.cancelTerm(actor, policy.id(), open.term(), motive, at);
        if (state == RenewalState.WITHDRAWN) {
            Map<String, Object> details = new LinkedHashMap<>();
            details.put("renewal", open.id().toString());
            details.put("term", open.term());
            details.put("reason", motive);
            details.put("cancelledInvoices", cancelled.size());
            audit.record(new AuditRecord("policy.renewal.withdrawn", OBJECT_TYPE, policy.id(), policy.number(), actor,
                    details));
        }
        return cancelled;
    }

    /**
     * Vérifie le renouvellement dans l'ordre (état et fenêtre, décision du terme, version, offre, formule, conditions,
     * prix, règles) et en calcule la période et le mode, de la durée du prix du nouveau terme.
     */
    private Proposed propose(Policy policy, RenewalInput input) {
        List<Segment> segments = ledger.currentSegments(policy.id());
        if (!inForceAtTerm(policy, segments)) {
            throw new BusinessException(ErrorCode.INVALID_STATE_TRANSITION, LocalizedMessage.of(
                    "Le contrat " + policy.number() + " n'est pas en vigueur à son terme du "
                            + DAY.format(policy.endsOn()) + " : il ne se renouvelle pas.",
                    "Policy " + policy.number() + " is not in force at its expiry on " + DAY.format(policy.endsOn())
                            + ": it cannot be renewed."));
        }
        RenewalTerms.Window window = window(policy);
        if (!window.contains(acts.today())) {
            throw new BusinessException(ErrorCode.INVALID_STATE_TRANSITION, LocalizedMessage.of(
                    "Le renouvellement du contrat " + policy.number() + " se prépare du " + DAY.format(window.opensOn())
                            + " au " + DAY.format(window.closesOn()) + ", son dernier jour couvert.",
                    "The renewal of policy " + policy.number() + " is prepared from " + DAY.format(window.opensOn())
                            + " to " + DAY.format(window.closesOn()) + ", its last day covered."));
        }
        requireUndecided(policy);
        String version = offers.renewalVersion(policy.productCode(), policy.versionNumber());
        Offer offer = offers.offer(policy.productCode(), version);
        requirePlan(policy, offer);
        RenewalChanges.Result result = RenewalChanges.apply(offer, policy.inputs(), policy.answers(),
                input.answers());
        SalePrice price = offers.price(policy.productCode(), version, new SaleRequest(policy.plan(),
                policy.options(), result.inputs(), policy.endsOn().plusDays(1)));
        List<SalePrice.SaleRule> blocking = price.rules().stream()
                .filter(rule -> BLOCKING_RULES.contains(rule.effect()))
                .toList();
        if (!blocking.isEmpty()) {
            throw new BusinessException(ErrorCode.UNDERWRITING_RULE, LocalizedMessage.of(
                    "Le renouvellement déclenche une règle de souscription : " + String.join(" ; ",
                            blocking.stream().map(rule -> rule.message().fr()).toList()),
                    "The renewal triggers an underwriting rule: " + String.join("; ",
                            blocking.stream().map(rule -> rule.message().en()).toList())));
        }
        List<SalePrice.SaleRule> warnings = price.rules().stream()
                .filter(rule -> WARNING.equals(rule.effect()))
                .toList();
        return new Proposed(policy.term() + 1, RenewalTerms.mode(price.termMonths()),
                RenewalTerms.next(policy.endsOn(), price.termMonths()), version, offer, result, price, warnings);
    }

    /** La formule et les garanties choisies du contrat existent encore dans la version de renouvellement : 409 sinon. */
    private static void requirePlan(Policy policy, Offer offer) {
        Optional<Offer.OfferPlan> plan = offer.plans().stream()
                .filter(candidate -> candidate.code().equals(policy.plan()))
                .findFirst();
        List<String> missing = plan.map(found -> policy.options().stream()
                        .filter(option -> found.coverages().stream().noneMatch(c -> c.code().equals(option)))
                        .toList())
                .orElse(List.of());
        if (plan.isEmpty() || !missing.isEmpty()) {
            String what = plan.isEmpty() ? "la formule « " + policy.plan() + " »"
                    : "les garanties " + String.join(", ", missing);
            String whatEn = plan.isEmpty() ? "plan \"" + policy.plan() + "\"" : "coverages " + String.join(", ", missing);
            throw new BusinessException(ErrorCode.PRODUCT_NOT_SELLABLE, LocalizedMessage.of(
                    "La version " + offer.versionNumber() + " du produit " + policy.productCode() + " ne propose plus "
                            + what + " : le contrat " + policy.number() + " ne se renouvelle pas à l'identique.",
                    "Version " + offer.versionNumber() + " of product " + policy.productCode() + " no longer offers "
                            + whatEn + ": policy " + policy.number() + " cannot be renewed as is."));
        }
    }

    /** Ni refusé, ni déjà renouvelé pour le terme suivant : 409 sinon. */
    private void requireUndecided(Policy policy) {
        Optional<PolicyTransaction> declined = declined(policy);
        if (declined.isPresent()) {
            throw new BusinessException(ErrorCode.INVALID_STATE_TRANSITION, LocalizedMessage.of(
                    "Le contrat " + policy.number() + " ne sera pas renouvelé : non-renouvellement enregistré le "
                            + DAY.format(declined.get().recordedAt().atZone(java.time.ZoneOffset.UTC).toLocalDate())
                            + ".",
                    "Policy " + policy.number() + " will not be renewed: non-renewal recorded on "
                            + DAY.format(declined.get().recordedAt().atZone(java.time.ZoneOffset.UTC).toLocalDate())
                            + "."));
        }
        if (renewals.accepted(policy.id(), policy.term() + 1).isPresent()) {
            throw new BusinessException(ErrorCode.INVALID_STATE_TRANSITION, LocalizedMessage.of(
                    "Le contrat " + policy.number() + " est déjà renouvelé pour le terme suivant.",
                    "Policy " + policy.number() + " is already renewed for the next term."));
        }
    }

    /** Ni annulé, ni résilié, ni échu : 409 sinon. */
    private void requireRunning(Policy policy, List<Segment> segments) {
        if (!running(policy, segments)) {
            throw new BusinessException(ErrorCode.INVALID_STATE_TRANSITION, LocalizedMessage.of(
                    "Le contrat " + policy.number() + " est annulé, résilié ou échu : son renouvellement ne se décide"
                            + " plus.",
                    "Policy " + policy.number() + " is void, cancelled or expired: its renewal can no longer be"
                            + " decided."));
        }
    }

    private boolean running(Policy policy, List<Segment> segments) {
        return segments.stream().noneMatch(segment -> segment.status() == PolicyStatus.VOID
                || segment.status() == PolicyStatus.CANCELLED) && !acts.today().isAfter(policy.endsOn());
    }

    private static boolean inForceAtTerm(Policy policy, List<Segment> segments) {
        return PolicyTimeline.statusOn(segments, policy.endsOn(), policy.endsOn()) == PolicyStatus.IN_FORCE;
    }

    /** Non-renouvellement du terme courant : transaction {@code NON_RENEWAL} postérieure au dernier renouvellement. */
    private Optional<PolicyTransaction> declined(Policy policy) {
        Optional<PolicyTransaction> found = Optional.empty();
        for (PolicyTransaction transaction : ledger.transactions(policy.id())) {
            if (transaction.type() == PolicyTransactionType.RENEWAL) {
                found = Optional.empty();
            } else if (transaction.type() == PolicyTransactionType.NON_RENEWAL) {
                found = Optional.of(transaction);
            }
        }
        return found;
    }

    private RenewalTerms.Window window(Policy policy) {
        return RenewalTerms.window(policy.endsOn(), properties.noticeDays());
    }
}
