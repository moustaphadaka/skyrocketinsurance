package com.skyrocket.core.quote;

import com.skyrocket.core.audit.AuditEntry;
import com.skyrocket.core.audit.AuditRecord;
import com.skyrocket.core.audit.AuditTrail;
import com.skyrocket.core.common.security.Actor;
import com.skyrocket.core.common.tenancy.TenantContext;
import com.skyrocket.core.common.web.CursorPage;
import com.skyrocket.core.evidence.EvidenceFile;
import com.skyrocket.core.evidence.EvidenceFiles;
import com.skyrocket.core.messaging.MessageChannel;
import com.skyrocket.core.org.AdminValidation;
import com.skyrocket.core.org.OnBehalfGrant;
import com.skyrocket.core.org.OnBehalfNotice;
import com.skyrocket.core.org.OnBehalfRequest;
import com.skyrocket.core.org.PermissionAction;
import com.skyrocket.core.org.PermissionDecision;
import com.skyrocket.core.org.PermissionService;
import com.skyrocket.core.party.Party;
import com.skyrocket.core.party.PartyService;
import com.skyrocket.core.product.Offer;
import com.skyrocket.core.product.ProductOffers;
import com.skyrocket.core.product.SalePrice;
import com.skyrocket.core.product.SaleRequest;
import com.skyrocket.core.task.OpenTask;
import com.skyrocket.core.task.TaskKind;
import com.skyrocket.core.task.Tasks;
import com.skyrocket.kernel.error.BusinessException;
import com.skyrocket.kernel.error.ErrorCode;
import com.skyrocket.kernel.error.FieldViolation;
import com.skyrocket.kernel.error.LocalizedMessage;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import java.util.function.Function;
import java.util.function.LongConsumer;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;

/**
 * Cycle de vie du devis (§5.2) : création en brouillon, modification du risque, tarification (prix figé),
 * comparaison des formules, émission (re-tarification, validité), révision et abandon. Ouvert aux rôles de la
 * souscription ({@code UNDERWRITER}, {@code BROKER}) et à l'administrateur du locataire.
 */
@Service
public class QuoteService {

    static final String[] ROLES = {"UNDERWRITER", "BROKER", "TENANT_ADMIN"};
    static final String OBJECT_TYPE = "QUOTE";
    /** File des tâches de renvoi : les souscripteurs, chacun dans la limite de sa délégation. */
    static final String REFERRAL_QUEUE = "UNDERWRITER";
    static final String TRANSFER_QUEUE = "UNDERWRITER";
    static final String BROKER = "BROKER";
    static final String UNDERWRITER = "UNDERWRITER";
    static final String TENANT_ADMIN = "TENANT_ADMIN";
    static final int MAX_COMMENT = 1000;
    private static final String EXCLUSION = "EXCLUSION";
    private static final String REFERRAL = "REFERRAL";

    private final QuoteRepository quotes;
    private final ProductOffers offers;
    private final PartyService parties;
    private final AuditTrail audit;
    private final QuoteProperties properties;
    private final PermissionService permissions;
    private final Tasks tasks;
    private final QuoteAcceptance acceptance;
    private final EvidenceFiles evidence;
    private final ApplicationEventPublisher events;
    private final AdminValidation adminValidation;
    private final Clock clock = Clock.systemUTC();

    QuoteService(
            QuoteRepository quotes,
            ProductOffers offers,
            PartyService parties,
            AuditTrail audit,
            QuoteProperties properties,
            PermissionService permissions,
            Tasks tasks,
            QuoteAcceptance acceptance,
            EvidenceFiles evidence,
            ApplicationEventPublisher events,
            AdminValidation adminValidation) {
        this.quotes = quotes;
        this.offers = offers;
        this.parties = parties;
        this.audit = audit;
        this.properties = properties;
        this.permissions = permissions;
        this.tasks = tasks;
        this.acceptance = acceptance;
        this.evidence = evidence;
        this.events = events;
        this.adminValidation = adminValidation;
    }

    /** Code d'acceptation en attente : canal, numéro, envoi, expiration, nouveau code possible, essais restants. */
    public record PendingAcceptance(MessageChannel channel, String recipient, Instant sentAt, Instant expiresAt,
            Instant resendAfter, int attemptsLeft) {}

    /** Date du jour (UTC, heure de Conakry). */
    public LocalDate today() {
        return LocalDate.now(clock);
    }

    @Transactional
    public Quote create(Actor actor, QuoteInput input) {
        actor.requireAnyRole(ROLES);
        TenantContext.require();
        QuoteRequests.Violations violations = new QuoteRequests.Violations();
        if (input.partyId() == null) {
            violations.required("/partyId");
        } else if (!partyExists(actor, input.partyId())) {
            violations.add("/partyId", "UNKNOWN_VALUE", "Aucun client " + input.partyId() + " dans votre locataire.",
                    "No client " + input.partyId() + " in your tenant.");
        }
        Offer offer = offer(input, violations);
        QuoteRequests.checkRisk(input, offer, today(), violations);
        QuoteAnswers.Declared declared = QuoteAnswers.declare(input, offer, violations);
        QuoteRequests.checkCapture(input, clock.instant(), violations);
        violations.throwIfAny();
        Quote created = quotes.insert(Quote.draft(quotes.nextNumber(today().getYear()), 1, input.partyId(),
                input.productCode(), input.versionNumber(), input.plan(), input.options(), declared.inputs(),
                declared.answers(), input.effectiveDate(), actor.username()).capturedOffline(input.capturedOfflineAt()));
        Map<String, Object> details = new LinkedHashMap<>();
        details.put("partyId", created.partyId().toString());
        details.put("product", created.productCode() + " " + created.versionNumber());
        details.put("plan", created.plan());
        if (created.capturedOfflineAt() != null) {
            details.put("capturedOfflineAt", created.capturedOfflineAt().toString());
        }
        record("quote.created", created, actor, details);
        return created;
    }

    /**
     * Nouvelle saisie du risque (brouillon, tarifé, renvoyé ou refusé par une règle) : le devis repasse en brouillon,
     * sans prix ; la tâche d'un renvoi en attente se ferme ({@code WITHDRAWN}). Un devis refusé par l'arbitre ne se
     * modifie plus.
     */
    @Transactional
    public Quote update(Actor actor, UUID id, QuoteInput input, LongConsumer precondition) {
        actor.requireAnyRole(ROLES);
        Quote current = existing(id);
        precondition.accept(current.version());
        if (current.declinedByArbitrator()) {
            throw declinedByArbitrator(current, LocalizedMessage.of("se modifier", "be updated"));
        }
        if (current.transferRejected()) {
            throw transferRejected(current);
        }
        requireState(current, "update", QuoteStatus.DRAFT, QuoteStatus.PRICED, QuoteStatus.REFERRED,
                QuoteStatus.DECLINED);
        QuoteRequests.Violations violations = new QuoteRequests.Violations();
        if (!Objects.equals(input.partyId(), current.partyId())) {
            violations.add("/partyId", "NOT_ALLOWED", "Le client d'un devis ne change pas.",
                    "A quote's client cannot change.");
        }
        if (!Objects.equals(input.productCode(), current.productCode())) {
            violations.add("/productCode", "NOT_ALLOWED", "Le produit d'un devis ne change pas.",
                    "A quote's product cannot change.");
        }
        if (!Objects.equals(input.versionNumber(), current.versionNumber())) {
            violations.add("/versionNumber", "NOT_ALLOWED", "La version de produit d'un devis ne change pas.",
                    "A quote's product version cannot change.");
        }
        violations.throwIfAny();
        Offer offer = offers.offer(current.productCode(), current.versionNumber());
        QuoteRequests.checkRisk(input, offer, today(), violations);
        QuoteAnswers.Declared declared = QuoteAnswers.declare(input, offer, violations);
        violations.throwIfAny();
        Quote updated = save(current.withRisk(input.plan(), input.options(), declared.inputs(), declared.answers(),
                input.effectiveDate(), actor.username()), current);
        if (current.status() == QuoteStatus.REFERRED) {
            tasks.closeFor(OBJECT_TYPE, current.id(), Set.of(TaskKind.QUOTE_REFERRAL), "WITHDRAWN", actor);
        }
        Map<String, Object> details = new LinkedHashMap<>();
        details.put("plan", updated.plan());
        details.put("options", updated.options());
        details.put("effectiveDate", updated.effectiveDate().toString());
        record("quote.updated", updated, actor, details);
        return updated;
    }

    /**
     * Tarifie à la date d'effet et fige le prix. Une remise au-delà de la délégation de l'appelant est refusée (400
     * {@code DISCOUNT_ABOVE_DELEGATION} sous la variable) ; puis les règles déclenchées décident : une exclusion refuse
     * le devis ({@code DECLINED}), un renvoi le met en attente d'arbitrage au niveau le plus élevé demandé
     * ({@code REFERRED}, tâche {@code QUOTE_REFERRAL}) sauf s'il est déjà accordé à ce niveau, sinon {@code PRICED}.
     */
    @Transactional
    public Quote price(Actor actor, UUID id, LongConsumer precondition) {
        actor.requireAnyRole(ROLES);
        Quote current = existing(id);
        precondition.accept(current.version());
        requireState(current, "price", QuoteStatus.DRAFT, QuoteStatus.PRICED);
        Offer offer = offers.offer(current.productCode(), current.versionNumber());
        QuoteAnswers.requireAnswers(current, offer);
        checkDiscounts(actor, current, offer);
        SalePrice price = salePrice(current, offer, current.plan(), current.options());
        Integer level = referralLevel(price.rules());
        Map<String, Object> details = priceDetails(price);
        if (!price.rules().isEmpty()) {
            details.put("rules", price.rules().stream().map(SalePrice.SaleRule::code).toList());
        }
        if (price.rules().stream().anyMatch(rule -> EXCLUSION.equals(rule.effect()))) {
            Quote declined = save(current.declined(price, actor.username()), current);
            record("quote.declined", declined, actor, details);
            return declined;
        }
        if (level != null && !current.referralApprovedFor(level)) {
            Quote referred = save(current.referred(price, level, actor.username()), current);
            tasks.open(new OpenTask(
                    TaskKind.QUOTE_REFERRAL,
                    LocalizedMessage.of(
                            "Renvoi du devis " + referred.reference() + " (niveau " + level + ")",
                            "Referral of quote " + referred.reference() + " (level " + level + ")"),
                    OBJECT_TYPE,
                    referred.id(),
                    referred.reference(),
                    "/souscription/devis/" + referred.id(),
                    REFERRAL_QUEUE,
                    Set.of(),
                    Set.of()), actor);
            details.put("level", level);
            record("quote.referred", referred, actor, details);
            return referred;
        }
        Quote priced = save(current.priced(price, actor.username()), current);
        record("quote.priced", priced, actor, details);
        return priced;
    }

    /**
     * Accorde le renvoi : l'appelant doit pouvoir arbitrer au niveau demandé ({@code ARBITRATE_REFERRAL}) ; le devis
     * redevient {@code PRICED}, émettable, et la tâche se ferme ({@code APPROVED}).
     */
    @Transactional
    public Quote approveReferral(
            Actor actor, UUID id, String comment, OnBehalfRequest onBehalf, LongConsumer precondition) {
        actor.requireAnyRole(ROLES);
        OnBehalfGrant grant = onBehalf == null ? null : adminValidation.authorize(actor, onBehalf);
        Quote current = existing(id);
        precondition.accept(current.version());
        requireState(current, "approveReferral", QuoteStatus.REFERRED);
        arbitrate(actor, current, grant);
        String text = comment(comment, false);
        Quote approved = save(current.approved(actor.username(), Instant.now(clock), text), current);
        tasks.closeFor(OBJECT_TYPE, current.id(), Set.of(TaskKind.QUOTE_REFERRAL), outcome("APPROVED", grant), actor);
        record("quote.referral_approved", approved, actor, onBehalfDetails(decisionDetails(approved), grant, false));
        noticeUnderwriters(actor, grant, approved, LocalizedMessage.of("Renvoi accordé", "Referral approved"));
        return approved;
    }

    /**
     * Refuse le renvoi, motif obligatoire : même contrôle que l'accord ; le devis est refusé ({@code DECLINED}),
     * définitivement, et la tâche se ferme ({@code REJECTED}).
     */
    @Transactional
    public Quote rejectReferral(
            Actor actor, UUID id, String comment, OnBehalfRequest onBehalf, LongConsumer precondition) {
        actor.requireAnyRole(ROLES);
        OnBehalfGrant grant = onBehalf == null ? null : adminValidation.authorize(actor, onBehalf);
        Quote current = existing(id);
        precondition.accept(current.version());
        requireState(current, "rejectReferral", QuoteStatus.REFERRED);
        arbitrate(actor, current, grant);
        String text = comment(comment, true);
        Quote rejected = save(current.rejected(actor.username(), Instant.now(clock), text), current);
        tasks.closeFor(OBJECT_TYPE, current.id(), Set.of(TaskKind.QUOTE_REFERRAL), outcome("REJECTED", grant), actor);
        record("quote.referral_rejected", rejected, actor, onBehalfDetails(decisionDetails(rejected), grant, false));
        noticeUnderwriters(actor, grant, rejected, LocalizedMessage.of("Renvoi refusé", "Referral rejected"));
        return rejected;
    }

    /**
     * Transmet un devis accepté à la corbeille des agents souscripteurs (courtier ou administrateur, matrice du
     * §3.3) : le devis passe
     * {@code TRANSFERRED} et une tâche {@code QUOTE_TRANSFER} s'ouvre dans la file UNDERWRITER, sans l'auteur.
     */
    @Transactional
    public Quote transfer(Actor actor, UUID id, String comment, LongConsumer precondition) {
        actor.requireAnyRole(BROKER, TENANT_ADMIN);
        Quote current = existing(id);
        precondition.accept(current.version());
        requireState(current, "transfer", QuoteStatus.ACCEPTED);
        String text = text(comment, "/comment", false);
        Quote.Transfer transfer = Quote.Transfer.start(Instant.now(clock), actor.username(), text);
        Quote transferred = save(current.transferred(transfer, actor.username()), current);
        tasks.open(new OpenTask(
                TaskKind.QUOTE_TRANSFER,
                LocalizedMessage.of(
                        "Dossier transmis : devis " + transferred.reference() + " par " + actor.username(),
                        "Transferred file: quote " + transferred.reference() + " by " + actor.username()),
                OBJECT_TYPE,
                transferred.id(),
                transferred.reference(),
                "/souscription/devis/" + transferred.id(),
                TRANSFER_QUEUE,
                Set.of(actor.subject()),
                Set.of(actor.username())), actor);
        Map<String, Object> details = new LinkedHashMap<>();
        if (text != null) {
            details.put("comment", text);
        }
        record("quote.transferred", transferred, actor, details);
        return transferred;
    }

    /**
     * Demande un complément au courtier (agent, pas l'auteur de la transmission, sans demande en attente) : une tâche
     * {@code QUOTE_COMPLEMENT} est confiée au courtier qui a transmis.
     */
    @Transactional
    public Quote requestComplement(Actor actor, UUID id, String message, LongConsumer precondition) {
        Quote current = transferHandled(actor, id, "requestComplement", null, precondition);
        if (current.transfer().complementRequested()) {
            throw complementPending(current, LocalizedMessage.of(
                    "attend déjà un complément du courtier", "is already waiting for a complement from the broker"));
        }
        String text = text(message, "/message", true);
        Quote.Transfer transfer = current.transfer().with(new Quote.Transfer.Exchange(
                Quote.Transfer.Exchange.REQUEST, Instant.now(clock), actor.username(), text));
        Quote asked = save(current.transferred(transfer, actor.username()), current);
        tasks.open(new OpenTask(
                TaskKind.QUOTE_COMPLEMENT,
                LocalizedMessage.of(
                        "Complément demandé : devis " + asked.reference(),
                        "Complement requested: quote " + asked.reference()),
                OBJECT_TYPE,
                asked.id(),
                asked.reference(),
                "/souscription/devis/" + asked.id(),
                null,
                transfer.transferredBy(),
                Set.of(),
                Set.of()), actor);
        record("quote.complement_requested", asked, actor, Map.of("message", text));
        return asked;
    }

    /**
     * Répond à la demande de complément (courtier ou administrateur, comme la transmission) : la tâche
     * {@code QUOTE_COMPLEMENT} se ferme ({@code PROVIDED}).
     */
    @Transactional
    public Quote sendComplement(Actor actor, UUID id, String message, LongConsumer precondition) {
        actor.requireAnyRole(BROKER, TENANT_ADMIN);
        Quote current = existing(id);
        precondition.accept(current.version());
        requireState(current, "sendComplement", QuoteStatus.TRANSFERRED);
        if (!current.transfer().complementRequested()) {
            throw new BusinessException(ErrorCode.INVALID_STATE_TRANSITION, LocalizedMessage.of(
                    "Aucun complément n'est demandé pour le devis " + current.reference() + ".",
                    "No complement is requested for quote " + current.reference() + "."));
        }
        String text = text(message, "/message", true);
        Quote.Transfer transfer = current.transfer().with(new Quote.Transfer.Exchange(
                Quote.Transfer.Exchange.RESPONSE, Instant.now(clock), actor.username(), text));
        Quote answered = save(current.transferred(transfer, actor.username()), current);
        tasks.closeFor(OBJECT_TYPE, current.id(), Set.of(TaskKind.QUOTE_COMPLEMENT), "PROVIDED", actor);
        record("quote.complement_provided", answered, actor, Map.of("message", text));
        return answered;
    }

    /**
     * Prend en charge le dossier transmis (agent, pas l'auteur, sans complément en attente) : le devis est prêt à
     * émettre ({@code READY_TO_BIND}) et la tâche {@code QUOTE_TRANSFER} se ferme ({@code CLAIMED}).
     */
    @Transactional
    public Quote claimTransfer(Actor actor, UUID id, OnBehalfRequest onBehalf, LongConsumer precondition) {
        OnBehalfGrant grant = onBehalf == null ? null : adminValidation.authorize(actor, onBehalf);
        Quote current = transferHandled(actor, id, "claimTransfer", grant, precondition);
        if (current.transfer().complementRequested()) {
            throw complementPending(current, LocalizedMessage.of(
                    "attend le complément demandé au courtier : il ne peut pas être pris en charge",
                    "is waiting for the complement requested from the broker: it cannot be taken on"));
        }
        boolean fourEyesLifted = onBehalfOnTransfer(actor, current, grant);
        Quote.Transfer transfer = current.transfer().claimed(Instant.now(clock), actor.username());
        Quote claimed = save(current.transferClaimed(transfer, actor.username()), current);
        tasks.closeFor(OBJECT_TYPE, current.id(), Set.of(TaskKind.QUOTE_TRANSFER), outcome("CLAIMED", grant), actor);
        Map<String, Object> details = new LinkedHashMap<>();
        details.put("transferredBy", transfer.transferredBy());
        record("quote.transfer_claimed", claimed, actor, onBehalfDetails(details, grant, fourEyesLifted));
        noticeUnderwriters(actor, grant, claimed,
                LocalizedMessage.of("Dossier transmis pris en charge", "Transferred file taken on"));
        return claimed;
    }

    /**
     * Refuse le dossier transmis, motif obligatoire (agent, pas l'auteur) : le devis est refusé ({@code DECLINED}),
     * définitivement ; la tâche de transmission se ferme ({@code REJECTED}), celle d'un complément en attente aussi
     * ({@code WITHDRAWN}).
     */
    @Transactional
    public Quote rejectTransfer(
            Actor actor, UUID id, String reason, OnBehalfRequest onBehalf, LongConsumer precondition) {
        OnBehalfGrant grant = onBehalf == null ? null : adminValidation.authorize(actor, onBehalf);
        Quote current = transferHandled(actor, id, "rejectTransfer", grant, precondition);
        boolean fourEyesLifted = onBehalfOnTransfer(actor, current, grant);
        String text = text(reason, "/reason", true);
        Quote.Transfer transfer = current.transfer().rejected(Instant.now(clock), actor.username(), text);
        Quote rejected = save(current.transferRejected(transfer, actor.username()), current);
        tasks.closeFor(OBJECT_TYPE, current.id(), Set.of(TaskKind.QUOTE_TRANSFER), outcome("REJECTED", grant), actor);
        tasks.closeFor(OBJECT_TYPE, current.id(), Set.of(TaskKind.QUOTE_COMPLEMENT), "WITHDRAWN", actor);
        Map<String, Object> details = new LinkedHashMap<>();
        details.put("reason", text);
        record("quote.transfer_rejected", rejected, actor, onBehalfDetails(details, grant, fourEyesLifted));
        noticeUnderwriters(actor, grant, rejected,
                LocalizedMessage.of("Dossier transmis refusé", "Transferred file rejected"));
        return rejected;
    }

    /**
     * Contrôle final de l'agent qui travaille seul (agent souscripteur ou administrateur) : le devis accepté et valable
     * devient prêt à émettre ({@code READY_TO_BIND}), sans transmission.
     */
    @Transactional
    public Quote finalCheck(Actor actor, UUID id, LongConsumer precondition) {
        actor.requireAnyRole(UNDERWRITER, TENANT_ADMIN);
        Quote current = existing(id);
        precondition.accept(current.version());
        requireState(current, "finalCheck", QuoteStatus.ACCEPTED);
        Quote ready = save(current.finalChecked(actor.username()), current);
        record("quote.final_checked", ready, actor, Map.of());
        return ready;
    }

    /**
     * Convertit le devis prêt à émettre en contrat (§5.1 étape 11) : le devis est verrouillé jusqu'à la fin de la
     * transaction (une seule émission à la fois), sa version vérifiée et son état contrôlé, puis {@code binder} émet le
     * contrat (module policy) et rend sa référence ; le devis devient {@code BOUND}, définitif. Agent souscripteur ou
     * administrateur ; le paiement est vérifié par l'émetteur.
     */
    @Transactional
    public Quote bind(Actor actor, UUID id, LongConsumer precondition, Function<Quote, Quote.Binding> binder) {
        actor.requireAnyRole(UNDERWRITER, TENANT_ADMIN);
        TenantContext.require();
        Quote current = quotes.lock(id).orElseThrow(() -> new BusinessException(ErrorCode.RESOURCE_NOT_FOUND,
                LocalizedMessage.of("Aucun devis " + id + " dans votre locataire.", "No quote " + id + " in your tenant.")));
        precondition.accept(current.version());
        requireState(current, "bind", QuoteStatus.READY_TO_BIND);
        Quote.Binding binding = Objects.requireNonNull(binder.apply(current), "binding");
        Quote bound = save(current.bound(binding, actor.username()), current);
        record("quote.bound", bound, actor, Map.of("policy", binding.policyNumber()));
        return bound;
    }

    /**
     * Devis transmis traité par un agent : rôle UNDERWRITER, pas l'auteur de la transmission, état TRANSFERRED. Au nom
     * de la souscription ({@code grant}), le rôle et la règle de l'auteur sont levés, l'état et la version restent.
     */
    private Quote transferHandled(
            Actor actor, UUID id, String action, OnBehalfGrant grant, LongConsumer precondition) {
        if (grant == null) {
            actor.requireAnyRole(UNDERWRITER);
        }
        Quote current = existing(id);
        precondition.accept(current.version());
        requireState(current, action, QuoteStatus.TRANSFERRED);
        if (grant == null && actor.username().equals(current.transfer().transferredBy())) {
            throw new BusinessException(ErrorCode.ACCESS_DENIED, LocalizedMessage.of(
                    "Vous avez transmis le devis " + current.reference() + " : un autre agent traite le dossier.",
                    "You transferred quote " + current.reference() + ": another agent handles the file."));
        }
        return current;
    }

    /** 409 : un complément est attendu (ou déjà demandé). */
    private static BusinessException complementPending(Quote quote, LocalizedMessage what) {
        return new BusinessException(ErrorCode.INVALID_STATE_TRANSITION, LocalizedMessage.of(
                "Le devis " + quote.reference() + " " + what.in("fr") + ".",
                "Quote " + quote.reference() + " " + what.in("en") + "."));
    }

    /** Tarifie chaque formule de l'offre avec la saisie du devis, sans rien enregistrer ni journaliser. */
    @Transactional(readOnly = true)
    public List<PlanComparison> compare(Actor actor, UUID id) {
        actor.requireAnyRole(ROLES);
        Quote current = existing(id);
        Offer offer = offers.offer(current.productCode(), current.versionNumber());
        QuoteAnswers.requireAnswers(current, offer);
        List<PlanComparison> comparisons = new ArrayList<>();
        for (Offer.OfferPlan plan : offer.plans()) {
            List<String> optional = QuoteRequests.optional(plan);
            List<String> options = current.options().stream().filter(optional::contains).toList();
            try {
                comparisons.add(new PlanComparison(plan.code(), plan.name(), salePrice(current, offer, plan.code(), options),
                        null));
            } catch (BusinessException refused) {
                if (refused.code() != ErrorCode.VALIDATION_FAILED && refused.code() != ErrorCode.PRICING_FAILED) {
                    throw refused;
                }
                comparisons.add(new PlanComparison(plan.code(), plan.name(), null, reason(refused)));
            }
        }
        return comparisons;
    }

    /**
     * Émet le devis tarifé : le re-tarifie ; une TTC différente enregistre le nouveau prix, laisse le devis tarifé et
     * rend 409 {@code QUOTE_PRICE_CHANGED} ; sinon le devis est émis, valable {@code validity-days} jours.
     */
    @Transactional(noRollbackFor = QuotePriceChangedException.class)
    public Quote issue(Actor actor, UUID id, LongConsumer precondition) {
        actor.requireAnyRole(ROLES);
        Quote current = existing(id);
        precondition.accept(current.version());
        requireState(current, "issue", QuoteStatus.PRICED);
        Offer offer = offers.offer(current.productCode(), current.versionNumber());
        QuoteAnswers.requireAnswers(current, offer);
        SalePrice fresh = salePrice(current, offer, current.plan(), current.options());
        if (fresh.invoice().total().compareTo(current.total()) != 0) {
            Quote repriced = save(current.priced(fresh, actor.username()), current);
            Map<String, Object> details = priceDetails(fresh);
            details.put("previousTotal", current.total().toPlainString());
            details.put("trigger", "issue");
            record("quote.priced", repriced, actor, details);
            throw new QuotePriceChangedException(LocalizedMessage.of(
                    "Le prix du devis " + current.reference() + " a changé depuis la tarification ("
                            + current.total().toPlainString() + " → " + fresh.invoice().total().toPlainString() + " "
                            + fresh.currency() + ") : vérifiez le nouveau prix puis émettez à nouveau.",
                    "The price of quote " + current.reference() + " changed since pricing ("
                            + current.total().toPlainString() + " → " + fresh.invoice().total().toPlainString() + " "
                            + fresh.currency() + "): check the new price, then issue again."));
        }
        LocalDate until = today().plusDays(properties.validityDays());
        Instant at = Instant.now(clock).truncatedTo(ChronoUnit.MICROS);
        Quote repriced = current.priced(fresh, actor.username());
        Quote issued = save(repriced.issued(until, at, actor.username(), QuoteAnswers.declaration(repriced, offer, at)),
                current);
        Map<String, Object> details = priceDetails(issued.price());
        details.put("validUntil", until.toString());
        record("quote.issued", issued, actor, details);
        events.publishEvent(new QuoteIssued(issued.id(), issued.partyId(), issued.reference(), issued.total(),
                issued.price().currency(), until, actor.username()));
        return issued;
    }

    /** Révise un devis émis ou expiré : nouvelle révision en brouillon, même saisie ; l'ancienne est remplacée. */
    @Transactional
    public Quote revise(Actor actor, UUID id, LongConsumer precondition) {
        actor.requireAnyRole(ROLES);
        Quote current = existing(id);
        precondition.accept(current.version());
        requireState(current, "revise", QuoteStatus.ISSUED, QuoteStatus.EXPIRED);
        Quote next;
        try {
            next = quotes.insert(current.nextRevision(actor.username()));
        } catch (DuplicateKeyException concurrent) {
            // Une autre révision de la même révision a été écrite entre la lecture et l'insertion.
            throw changedMeanwhile(current);
        }
        save(current.superseded(next.id(), actor.username()), current);
        record("quote.revised", current, actor, Map.of("next", next.reference(), "nextId", next.id().toString()));
        record("quote.created", next, actor, Map.of("revisionOf", current.reference()));
        return next;
    }

    /** Abandonne un devis en brouillon, tarifé, renvoyé (sa tâche se ferme) ou émis. */
    @Transactional
    public Quote cancel(Actor actor, UUID id, LongConsumer precondition) {
        actor.requireAnyRole(ROLES);
        Quote current = existing(id);
        precondition.accept(current.version());
        QuoteStatus before = current.effectiveStatus(today());
        requireState(current, "cancel", QuoteStatus.DRAFT, QuoteStatus.PRICED, QuoteStatus.REFERRED,
                QuoteStatus.ISSUED);
        Quote cancelled = save(current.cancelled(actor.username()), current);
        if (before == QuoteStatus.REFERRED) {
            tasks.closeFor(OBJECT_TYPE, current.id(), Set.of(TaskKind.QUOTE_REFERRAL), "CANCELLED", actor);
        }
        record("quote.cancelled", cancelled, actor, Map.of("previousStatus", before.name()));
        return cancelled;
    }

    @Transactional(readOnly = true)
    public Quote find(Actor actor, UUID id) {
        actor.requireAnyRole(ROLES);
        return existing(id);
    }

    /** Révisions du numéro du devis, la plus récente d'abord. */
    @Transactional(readOnly = true)
    public List<Quote> revisions(Actor actor, UUID id) {
        actor.requireAnyRole(ROLES);
        return quotes.revisions(existing(id).number());
    }

    /** Devis du filtre, les plus récents d'abord ; {@code limit} lignes au plus après {@code after}. */
    @Transactional(readOnly = true)
    public List<Quote> list(Actor actor, QuoteFilter filter, int limit, String after) {
        actor.requireAnyRole(ROLES);
        TenantContext.require();
        return quotes.list(filter, today(), limit, after);
    }

    /** Journal du devis (cette révision), dans l'ordre. */
    @Transactional(readOnly = true)
    public List<AuditEntry> history(Actor actor, UUID id) {
        actor.requireAnyRole(ROLES);
        Quote quote = existing(id);
        return audit.entriesFor(OBJECT_TYPE, quote.id(), CursorPage.Request.of(null, 200, 200, 200));
    }

    /**
     * Actions permises au devis dans son état du jour ; l'accord et le refus d'un renvoi seulement si l'appelant peut
     * arbitrer à son niveau.
     */
    public Set<String> allowedActions(Actor actor, Quote quote) {
        return switch (quote.effectiveStatus(today())) {
            case DRAFT -> Set.of("update", "price", "compare", "cancel");
            case PRICED -> Set.of("update", "price", "compare", "issue", "cancel");
            case REFERRED -> arbitration(actor, quote).allowed()
                    ? Set.of("update", "compare", "cancel", "approveReferral", "rejectReferral")
                    : actor.has(TENANT_ADMIN)
                            ? Set.of("update", "compare", "cancel", "approveReferralOnBehalf", "rejectReferralOnBehalf")
                            : Set.of("update", "compare", "cancel");
            case DECLINED -> quote.declinedByArbitrator() || quote.transferRejected()
                    ? Set.of()
                    : Set.of("update", "compare");
            case ISSUED -> issuedActions(actor, quote);
            case EXPIRED -> Set.of("revise");
            case ACCEPTED -> acceptedActions(actor);
            case TRANSFERRED -> transferActions(actor, quote);
            case READY_TO_BIND -> actor.has(UNDERWRITER) || actor.has(TENANT_ADMIN) ? Set.of("bind") : Set.of();
            case BOUND, SUPERSEDED, CANCELLED -> Set.of();
        };
    }

    /**
     * Devis transmis : l'agent (pas l'auteur) demande un complément, prend en charge ou refuse, mais ne prend pas en
     * charge tant qu'un complément est attendu ; le courtier répond au complément demandé.
     */
    private static Set<String> transferActions(Actor actor, Quote quote) {
        boolean pending = quote.transfer().complementRequested();
        Set<String> actions = new TreeSet<>();
        if (actor.has(UNDERWRITER) && !actor.username().equals(quote.transfer().transferredBy())) {
            actions.add("rejectTransfer");
            if (!pending) {
                actions.add("requestComplement");
                actions.add("claimTransfer");
            }
        }
        if (transmits(actor) && pending) {
            actions.add("sendComplement");
        }
        boolean author = actor.username().equals(quote.transfer().transferredBy());
        if (actor.has(TENANT_ADMIN) && (!actor.has(UNDERWRITER) || author)) {
            actions.add("rejectTransferOnBehalf");
            if (!pending) {
                actions.add("claimTransferOnBehalf");
            }
        }
        return Set.copyOf(actions);
    }

    /** Devis accepté : le courtier (ou l'administrateur) le transmet ; l'agent (ou l'administrateur) fait le contrôle final. */
    private static Set<String> acceptedActions(Actor actor) {
        Set<String> actions = new TreeSet<>();
        if (transmits(actor)) {
            actions.add("transfer");
        }
        if (actor.has(UNDERWRITER) || actor.has(TENANT_ADMIN)) {
            actions.add("finalCheck");
        }
        return Set.copyOf(actions);
    }

    /** Transmet un devis et répond aux compléments : courtier ou administrateur du locataire (§3.3). */
    private static boolean transmits(Actor actor) {
        return actor.has(BROKER) || actor.has(TENANT_ADMIN);
    }

    /** Devis émis : demander l'acceptation si le client est joignable, saisir le code si un code est en attente. */
    private Set<String> issuedActions(Actor actor, Quote quote) {
        Set<String> actions = new TreeSet<>(List.of("compare", "revise", "cancel"));
        if (!acceptanceChannels(actor, quote).isEmpty()) {
            actions.add("requestAcceptance");
        }
        if (acceptance.pending(quote).isPresent()) {
            actions.add("accept");
        }
        if (actor.has(TENANT_ADMIN)) {
            actions.add("acceptOnBehalf");
        }
        return Set.copyOf(actions);
    }

    /**
     * Envoie au client un code à usage unique qui vaut acceptation du devis émis (§5.1 étape 8) : le code en attente est
     * remplacé, le devis touché (nouvelle version), le dossier de preuve complété des documents présentés (première
     * demande) et de l'envoi du code.
     */
    @Transactional
    public Quote requestAcceptance(Actor actor, UUID id, MessageChannel channel, ClientContext context,
            LongConsumer precondition) {
        actor.requireAnyRole(ROLES);
        Quote current = existing(id);
        precondition.accept(current.version());
        requireState(current, "requestAcceptance", QuoteStatus.ISSUED);
        acceptance.requireAvailable();
        if (channel == null) {
            QuoteRequests.Violations violations = new QuoteRequests.Violations();
            violations.required("/channel");
            violations.throwIfAny();
        }
        Party party = parties.find(actor, current.partyId());
        String recipient = acceptance.recipient(party, channel);
        acceptance.checkRate(current);
        Quote touched = save(current.touched(actor.username()), current);
        acceptance.send(actor, touched, party, channel, recipient, context);
        Map<String, Object> details = new LinkedHashMap<>();
        details.put("channel", channel.name());
        details.put("recipient", recipient);
        record("quote.acceptance_requested", touched, actor, details);
        return touched;
    }

    /**
     * Accepte le devis émis avec le code dicté par le client : un code faux compte un essai, qui reste compté malgré
     * l'erreur ; le bon code est consommé, le devis passe {@code ACCEPTED} et le consentement entre au dossier.
     */
    @Transactional(noRollbackFor = InvalidAcceptanceCodeException.class)
    public Quote accept(Actor actor, UUID id, String code, ClientContext context, LongConsumer precondition) {
        actor.requireAnyRole(ROLES);
        Quote current = existing(id);
        precondition.accept(current.version());
        requireState(current, "accept", QuoteStatus.ISSUED);
        acceptance.requireAvailable();
        if (code == null || !code.matches("[0-9]{6}")) {
            QuoteRequests.Violations violations = new QuoteRequests.Violations();
            violations.add("/code", "INVALID_VALUE", "Le code compte 6 chiffres.", "The code has 6 digits.");
            violations.throwIfAny();
        }
        QuoteAcceptance.Verdict verdict = acceptance.verify(current, code);
        if (!verdict.accepted()) {
            Map<String, Object> details = new LinkedHashMap<>();
            details.put("attemptsLeft", verdict.attemptsLeft());
            details.put("locked", verdict.attemptsLeft() == 0);
            record("quote.acceptance_failed", current, actor, details);
            throw new InvalidAcceptanceCodeException(current, verdict.attemptsLeft());
        }
        Party party = parties.find(actor, current.partyId());
        Quote.Acceptance trace = new Quote.Acceptance(verdict.code().channel().name(), verdict.code().recipient(),
                verdict.code().sentAt(), Instant.now(clock).truncatedTo(ChronoUnit.MICROS), actor.username(), null);
        Quote accepted = save(current.accepted(trace, actor.username()), current);
        acceptance.consent(actor, accepted, party, verdict.code(), context);
        Map<String, Object> details = new LinkedHashMap<>();
        details.put("channel", trace.channel());
        details.put("recipient", trace.recipient());
        record("quote.accepted", accepted, actor, details);
        return accepted;
    }

    /**
     * Accepte le devis émis au nom du client (ADR-0049) : un administrateur, avec un motif et son code personnel,
     * consigne l'accord que le client n'a pas pu donner par code (client sans réseau, téléphone perdu…). Le code
     * d'acceptation en attente est remplacé ; le dossier de preuve dit qu'aucun code n'a été saisi par le client, et
     * le client en est prévenu sur son canal préféré. Le devis doit être émis et non expiré.
     */
    @Transactional
    public Quote acceptOnBehalf(Actor actor, UUID id, OnBehalfRequest onBehalf, ClientContext context,
            LongConsumer precondition) {
        OnBehalfGrant grant = adminValidation.authorize(actor, onBehalf);
        Quote current = existing(id);
        precondition.accept(current.version());
        requireState(current, "accept", QuoteStatus.ISSUED);
        Party party = parties.find(actor, current.partyId());
        acceptance.replacePending(current.id());
        Quote.Acceptance trace = new Quote.Acceptance(null, null, null,
                Instant.now(clock).truncatedTo(ChronoUnit.MICROS), actor.username(), grant.reason());
        Quote accepted = save(current.accepted(trace, actor.username()), current);
        acceptance.consentOnBehalf(actor, accepted, party, grant, context);
        Map<String, Object> details = new LinkedHashMap<>(grant.details("CLIENT", false));
        details.put("clientReachable", !QuoteAcceptance.channels(party).isEmpty());
        record("quote.accepted", accepted, actor, details);
        events.publishEvent(new QuoteAcceptedOnBehalf(accepted.id(), accepted.partyId(), accepted.reference(),
                actor.username(), trace.acceptedAt()));
        return accepted;
    }

    /** Code d'acceptation en attente et valable d'un devis émis non expiré ; vide sinon. */
    @Transactional(readOnly = true)
    public Optional<PendingAcceptance> pendingAcceptance(Quote quote) {
        return quote.effectiveStatus(today()) == QuoteStatus.ISSUED ? acceptance.pending(quote) : Optional.empty();
    }

    /** Canaux par lesquels le client du devis peut recevoir un code. */
    @Transactional(readOnly = true)
    public List<MessageChannel> acceptanceChannels(Actor actor, Quote quote) {
        return QuoteAcceptance.channels(parties.find(actor, quote.partyId()));
    }

    /** Vrai si le devis a un dossier de preuve (un code a été demandé). */
    @Transactional(readOnly = true)
    public boolean hasEvidence(Quote quote) {
        return evidence.exists(OBJECT_TYPE, quote.id());
    }

    /** Dossier de preuve du devis, avec la vérification de son intégrité et la clé publique du cachet. */
    @Transactional(readOnly = true)
    public EvidenceFile evidence(Actor actor, UUID id) {
        actor.requireAnyRole(ROLES);
        Quote quote = existing(id);
        return evidence.file(OBJECT_TYPE, quote.id());
    }

    /**
     * Refuse (400, sous la variable) toute remise que l'appelant ne peut pas accorder : chaque variable lue par une
     * étape d'ajustement dont la valeur est négative est une remise en pourcentage, vérifiée par « puis-je ? »
     * ({@code GRANT_DISCOUNT}) au jour, sur le produit du devis.
     */
    private void checkDiscounts(Actor actor, Quote quote, Offer offer) {
        QuoteRequests.Violations violations = new QuoteRequests.Violations();
        for (Offer.OfferVariable variable : offer.variables()) {
            JsonNode value = quote.inputs().get(variable.code());
            if (!variable.adjustment() || value == null || !value.isNumber() || value.decimalValue().signum() >= 0) {
                continue;
            }
            BigDecimal discount = value.decimalValue().abs();
            PermissionDecision decision = permissions.check(TenantContext.require(), actor.username(), actor.roles(),
                    PermissionAction.GRANT_DISCOUNT, quote.productCode(), discount, today());
            if (!decision.allowed()) {
                String percent = discount.stripTrailingZeros().toPlainString();
                violations.add(QuoteAnswers.pointer(offer, variable.code()), "DISCOUNT_ABOVE_DELEGATION",
                        "Remise de " + percent + " % refusée : " + decision.reason().in("fr"),
                        "Discount of " + percent + "% refused: " + decision.reason().in("en"));
            }
        }
        violations.throwIfAny();
    }

    /** Niveau le plus élevé des renvois déclenchés ; null sans renvoi. */
    private static Integer referralLevel(List<SalePrice.SaleRule> rules) {
        return rules.stream()
                .filter(rule -> REFERRAL.equals(rule.effect()) && rule.level() != null)
                .map(SalePrice.SaleRule::level)
                .max(Integer::compare)
                .orElse(null);
    }

    /** « Puis-je arbitrer ce renvoi ? » au niveau demandé, sur le produit du devis, au jour. */
    private PermissionDecision arbitration(Actor actor, Quote quote) {
        return permissions.check(TenantContext.require(), actor.username(), actor.roles(),
                PermissionAction.ARBITRATE_REFERRAL, quote.productCode(), BigDecimal.valueOf(quote.referral().level()),
                today());
    }

    /** Arbitre le renvoi ; au nom de la souscription, le recours n'est permis que si l'arbitrage normal est refusé. */
    private void arbitrate(Actor actor, Quote quote, OnBehalfGrant grant) {
        if (grant == null) {
            requireArbitrator(actor, quote);
        } else {
            AdminValidation.requireNeeded(arbitration(actor, quote).allowed());
        }
    }

    /**
     * Au nom de la souscription sur un dossier transmis : le recours sert si l'administrateur n'est pas agent
     * souscripteur ou s'il a lui-même transmis le dossier (les quatre yeux sont alors levés). Rend
     * {@code fourEyesLifted}.
     */
    private static boolean onBehalfOnTransfer(Actor actor, Quote quote, OnBehalfGrant grant) {
        if (grant == null) {
            return false;
        }
        boolean fourEyesLifted = actor.username().equals(quote.transfer().transferredBy());
        AdminValidation.requireNeeded(actor.has(UNDERWRITER) && !fourEyesLifted);
        return fourEyesLifted;
    }

    /** Issue de la tâche fermée : {@code <ISSUE>_ON_BEHALF} au nom de la souscription. */
    private static String outcome(String issue, OnBehalfGrant grant) {
        return grant == null ? issue : issue + "_ON_BEHALF";
    }

    /** Détails d'audit, complétés de la trace du recours ({@code onBehalfOf} UNDERWRITER) s'il y en a un. */
    private static Map<String, Object> onBehalfDetails(
            Map<String, Object> details, OnBehalfGrant grant, boolean fourEyesLifted) {
        if (grant == null) {
            return details;
        }
        Map<String, Object> all = new LinkedHashMap<>(details);
        all.putAll(grant.details(UNDERWRITER, fourEyesLifted));
        return all;
    }

    /** Prévient la file des agents souscripteurs qu'un administrateur a décidé à leur place. */
    private void noticeUnderwriters(Actor actor, OnBehalfGrant grant, Quote quote, LocalizedMessage action) {
        if (grant != null) {
            adminValidation.notice(actor, grant, new OnBehalfNotice(UNDERWRITER, action, OBJECT_TYPE, quote.id(),
                    quote.reference(), "/souscription/devis/" + quote.id()));
        }
    }

    /** 403 si l'appelant ne peut pas arbitrer : {@code ACCESS_DENIED} pour son rôle, sinon {@code DELEGATION_EXCEEDED}. */
    private void requireArbitrator(Actor actor, Quote quote) {
        PermissionDecision decision = arbitration(actor, quote);
        if (decision.allowed()) {
            return;
        }
        int level = quote.referral().level();
        throw new BusinessException(
                decision.source() == PermissionDecision.DecisionSource.ROLE
                        ? ErrorCode.ACCESS_DENIED
                        : ErrorCode.DELEGATION_EXCEEDED,
                LocalizedMessage.of(
                        "Le renvoi du devis " + quote.reference() + " demande un arbitre de niveau " + level + " : "
                                + decision.reason().in("fr"),
                        "The referral of quote " + quote.reference() + " needs an arbitrator of level " + level + ": "
                                + decision.reason().in("en")));
    }

    /** Commentaire nettoyé (null s'il est vide) ; 400 sous {@code /comment} s'il manque alors qu'exigé ou dépasse 1000. */
    private static String comment(String comment, boolean required) {
        return text(comment, "/comment", required);
    }

    /** Texte libre nettoyé (null s'il est vide) ; 400 sous {@code pointer} s'il manque alors qu'exigé ou dépasse 1000. */
    private static String text(String value, String pointer, boolean required) {
        String text = value == null || value.isBlank() ? null : value.strip();
        QuoteRequests.Violations violations = new QuoteRequests.Violations();
        if (text == null && required) {
            violations.required(pointer);
        } else if (text != null && text.length() > MAX_COMMENT) {
            violations.add(pointer, "TOO_LONG", MAX_COMMENT + " caractères au plus.",
                    MAX_COMMENT + " characters at most.");
        }
        violations.throwIfAny();
        return text;
    }

    /** 409 : un dossier refusé par l'agent est définitif. */
    private static BusinessException transferRejected(Quote quote) {
        return new BusinessException(ErrorCode.INVALID_STATE_TRANSITION, LocalizedMessage.of(
                "Le dossier du devis " + quote.reference() + " a été refusé par l'agent "
                        + quote.transfer().rejectedBy() + " : il ne peut plus se modifier.",
                "The file of quote " + quote.reference() + " was rejected by agent " + quote.transfer().rejectedBy()
                        + ": it can no longer be updated."));
    }

    private static Map<String, Object> decisionDetails(Quote quote) {
        Map<String, Object> details = new LinkedHashMap<>();
        details.put("level", quote.referral().level());
        if (quote.referral().comment() != null) {
            details.put("comment", quote.referral().comment());
        }
        return details;
    }

    /** 409 : un devis refusé par l'arbitre est définitif. */
    private static BusinessException declinedByArbitrator(Quote quote, LocalizedMessage verb) {
        return new BusinessException(ErrorCode.INVALID_STATE_TRANSITION, LocalizedMessage.of(
                "Le devis " + quote.reference() + " a été refusé par l'arbitre " + quote.referral().decidedBy()
                        + " : il ne peut plus " + verb.in("fr") + ".",
                "Quote " + quote.reference() + " was declined by arbitrator " + quote.referral().decidedBy()
                        + ": it can no longer " + verb.in("en") + "."));
    }

    /** Client du devis, lu sans acteur pour une notification (usage interne, jamais exposé par l'API). */
    @Transactional(readOnly = true)
    public Optional<UUID> partyOf(UUID quoteId) {
        TenantContext.require();
        return quotes.find(quoteId).map(Quote::partyId);
    }

    private Quote existing(UUID id) {
        TenantContext.require();
        return quotes.find(id).orElseThrow(() -> new BusinessException(ErrorCode.RESOURCE_NOT_FOUND, LocalizedMessage.of(
                "Aucun devis " + id + " dans votre locataire.", "No quote " + id + " in your tenant.")));
    }

    private boolean partyExists(Actor actor, UUID id) {
        try {
            parties.find(actor, id);
            return true;
        } catch (BusinessException unknown) {
            if (unknown.code() == ErrorCode.RESOURCE_NOT_FOUND) {
                return false;
            }
            throw unknown;
        }
    }

    /** Offre de la version demandée ; null (avec l'erreur) si elle manque ou est inconnue. */
    private Offer offer(QuoteInput input, QuoteRequests.Violations violations) {
        if (input.productCode() == null || input.productCode().isBlank()) {
            violations.required("/productCode");
            return null;
        }
        if (input.versionNumber() == null || input.versionNumber().isBlank()) {
            violations.required("/versionNumber");
            return null;
        }
        try {
            return offers.offer(input.productCode(), input.versionNumber());
        } catch (BusinessException unknown) {
            if (unknown.code() != ErrorCode.RESOURCE_NOT_FOUND) {
                throw unknown;
            }
            violations.add("/versionNumber", "UNKNOWN_VALUE",
                    "Aucune version " + input.versionNumber() + " du produit " + input.productCode() + ".",
                    "No version " + input.versionNumber() + " of product " + input.productCode() + ".");
            return null;
        }
    }

    /** Prix de vente de la saisie ; les erreurs d'une variable sont rapportées sous sa question. */
    private SalePrice salePrice(Quote quote, Offer offer, String plan, List<String> options) {
        try {
            return offers.price(quote.productCode(), quote.versionNumber(),
                    new SaleRequest(plan, options, quote.inputs(), quote.effectiveDate()));
        } catch (BusinessException refused) {
            throw QuoteAnswers.underQuestions(refused, offer);
        }
    }

    private Quote save(Quote changed, Quote current) {
        try {
            return quotes.update(changed, current.version());
        } catch (OptimisticLockingFailureException concurrent) {
            throw changedMeanwhile(current);
        }
    }

    /** 412 : le devis a changé depuis sa lecture. */
    private static BusinessException changedMeanwhile(Quote current) {
        return new BusinessException(ErrorCode.PRECONDITION_FAILED, LocalizedMessage.of(
                "Le devis " + current.reference() + " a été modifié entre-temps : relisez-le.",
                "Quote " + current.reference() + " changed in the meantime: read it again."));
    }

    /** 409 {@code INVALID_STATE_TRANSITION} si l'état du jour du devis n'est pas l'un de {@code allowed}. */
    private void requireState(Quote quote, String action, QuoteStatus... allowed) {
        QuoteStatus status = quote.effectiveStatus(today());
        for (QuoteStatus candidate : allowed) {
            if (candidate == status) {
                return;
            }
        }
        LocalizedMessage verb = switch (action) {
            case "update" -> LocalizedMessage.of("se modifier", "be updated");
            case "price" -> LocalizedMessage.of("se tarifer", "be priced");
            case "issue" -> LocalizedMessage.of("s'émettre", "be issued");
            case "revise" -> LocalizedMessage.of("se réviser", "be revised");
            case "approveReferral" -> LocalizedMessage.of("voir son renvoi accordé", "have its referral approved");
            case "rejectReferral" -> LocalizedMessage.of("voir son renvoi refusé", "have its referral rejected");
            case "requestAcceptance" -> LocalizedMessage.of("se faire accepter", "be accepted");
            case "accept" -> LocalizedMessage.of("s'accepter", "be accepted");
            case "transfer" -> LocalizedMessage.of("se transmettre", "be transferred");
            case "requestComplement" -> LocalizedMessage.of("faire l'objet d'une demande de complément",
                    "receive a complement request");
            case "sendComplement" -> LocalizedMessage.of("recevoir de complément", "receive a complement");
            case "claimTransfer" -> LocalizedMessage.of("être pris en charge", "be taken on");
            case "rejectTransfer" -> LocalizedMessage.of("voir son dossier refusé", "have its file rejected");
            case "finalCheck" -> LocalizedMessage.of("passer le contrôle final", "pass the final check");
            case "bind" -> LocalizedMessage.of("être converti en contrat", "be bound into a policy");
            default -> LocalizedMessage.of("s'abandonner", "be cancelled");
        };
        LocalizedMessage state = stateLabel(status);
        throw new BusinessException(ErrorCode.INVALID_STATE_TRANSITION, LocalizedMessage.of(
                "Le devis " + quote.reference() + " est " + state.in("fr") + " : il ne peut pas " + verb.in("fr") + ".",
                "Quote " + quote.reference() + " is " + state.in("en") + ": it cannot " + verb.in("en") + "."));
    }

    static LocalizedMessage stateLabel(QuoteStatus status) {
        return switch (status) {
            case DRAFT -> LocalizedMessage.of("en brouillon", "a draft");
            case PRICED -> LocalizedMessage.of("tarifé", "priced");
            case REFERRED -> LocalizedMessage.of("renvoyé pour arbitrage", "referred for arbitration");
            case DECLINED -> LocalizedMessage.of("refusé", "declined");
            case ISSUED -> LocalizedMessage.of("émis", "issued");
            case ACCEPTED -> LocalizedMessage.of("accepté", "accepted");
            case TRANSFERRED -> LocalizedMessage.of("transmis à l'agent", "transferred to the agent");
            case READY_TO_BIND -> LocalizedMessage.of("prêt à émettre", "ready to bind");
            case BOUND -> LocalizedMessage.of("converti en contrat", "bound into a policy");
            case SUPERSEDED -> LocalizedMessage.of("remplacé par une révision", "superseded by a revision");
            case CANCELLED -> LocalizedMessage.of("abandonné", "cancelled");
            case EXPIRED -> LocalizedMessage.of("expiré", "expired");
        };
    }

    /** Raison lisible d'un refus de tarification : la première erreur de saisie, sinon le détail. */
    private static LocalizedMessage reason(BusinessException refused) {
        if (refused.violations().isEmpty()) {
            return refused.detail();
        }
        FieldViolation first = refused.violations().get(0);
        return LocalizedMessage.of(first.pointer() + " : " + first.message().in("fr"),
                first.pointer() + ": " + first.message().in("en"));
    }

    private static Map<String, Object> priceDetails(SalePrice price) {
        Map<String, Object> details = new LinkedHashMap<>();
        details.put("total", price.invoice().total().toPlainString());
        details.put("currency", price.currency());
        details.put("pack", price.pack().jurisdiction() + " " + price.pack().version());
        return details;
    }

    private void record(String action, Quote quote, Actor actor, Map<String, Object> details) {
        audit.record(new AuditRecord(action, OBJECT_TYPE, quote.id(), quote.reference(), actor, details));
    }
}
