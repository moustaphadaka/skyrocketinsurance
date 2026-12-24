package com.skyrocket.core.quote;

import com.skyrocket.core.audit.AuditEntry;
import com.skyrocket.core.audit.AuditRecord;
import com.skyrocket.core.audit.AuditTrail;
import com.skyrocket.core.common.security.Actor;
import com.skyrocket.core.common.tenancy.TenantContext;
import com.skyrocket.core.common.web.CursorPage;
import com.skyrocket.core.party.PartyService;
import com.skyrocket.core.product.Offer;
import com.skyrocket.core.product.ProductOffers;
import com.skyrocket.core.product.SalePrice;
import com.skyrocket.core.product.SaleRequest;
import com.skyrocket.kernel.error.BusinessException;
import com.skyrocket.kernel.error.ErrorCode;
import com.skyrocket.kernel.error.FieldViolation;
import com.skyrocket.kernel.error.LocalizedMessage;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.LongConsumer;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Cycle de vie du devis (§5.2) : création en brouillon, modification du risque, tarification (prix figé),
 * comparaison des formules, émission (re-tarification, validité), révision et abandon. Ouvert aux rôles de la
 * souscription ({@code UNDERWRITER}, {@code BROKER}) et à l'administrateur du locataire.
 */
@Service
public class QuoteService {

    static final String[] ROLES = {"UNDERWRITER", "BROKER", "TENANT_ADMIN"};
    static final String OBJECT_TYPE = "QUOTE";

    private final QuoteRepository quotes;
    private final ProductOffers offers;
    private final PartyService parties;
    private final AuditTrail audit;
    private final QuoteProperties properties;
    private final Clock clock = Clock.systemUTC();

    QuoteService(
            QuoteRepository quotes,
            ProductOffers offers,
            PartyService parties,
            AuditTrail audit,
            QuoteProperties properties) {
        this.quotes = quotes;
        this.offers = offers;
        this.parties = parties;
        this.audit = audit;
        this.properties = properties;
    }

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
        violations.throwIfAny();
        Quote created = quotes.insert(Quote.draft(quotes.nextNumber(today().getYear()), 1, input.partyId(),
                input.productCode(), input.versionNumber(), input.plan(), input.options(), input.inputs(),
                input.effectiveDate(), actor.username()));
        Map<String, Object> details = new LinkedHashMap<>();
        details.put("partyId", created.partyId().toString());
        details.put("product", created.productCode() + " " + created.versionNumber());
        details.put("plan", created.plan());
        record("quote.created", created, actor, details);
        return created;
    }

    /** Nouvelle saisie du risque (brouillon ou tarifé) : le devis repasse en brouillon, sans prix. */
    @Transactional
    public Quote update(Actor actor, UUID id, QuoteInput input, LongConsumer precondition) {
        actor.requireAnyRole(ROLES);
        Quote current = existing(id);
        precondition.accept(current.version());
        requireState(current, "update", QuoteStatus.DRAFT, QuoteStatus.PRICED);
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
        QuoteRequests.checkRisk(input, offers.offer(current.productCode(), current.versionNumber()), today(), violations);
        violations.throwIfAny();
        Quote updated = save(current.withRisk(input.plan(), input.options(), input.inputs(), input.effectiveDate(),
                actor.username()), current);
        Map<String, Object> details = new LinkedHashMap<>();
        details.put("plan", updated.plan());
        details.put("options", updated.options());
        details.put("effectiveDate", updated.effectiveDate().toString());
        record("quote.updated", updated, actor, details);
        return updated;
    }

    /** Tarifie à la date d'effet et fige le prix : {@code PRICED}. */
    @Transactional
    public Quote price(Actor actor, UUID id, LongConsumer precondition) {
        actor.requireAnyRole(ROLES);
        Quote current = existing(id);
        precondition.accept(current.version());
        requireState(current, "price", QuoteStatus.DRAFT, QuoteStatus.PRICED);
        Quote priced = save(current.priced(salePrice(current, current.plan(), current.options()), actor.username()),
                current);
        record("quote.priced", priced, actor, priceDetails(priced.price()));
        return priced;
    }

    /** Tarifie chaque formule de l'offre avec la saisie du devis, sans rien enregistrer ni journaliser. */
    @Transactional(readOnly = true)
    public List<PlanComparison> compare(Actor actor, UUID id) {
        actor.requireAnyRole(ROLES);
        Quote current = existing(id);
        Offer offer = offers.offer(current.productCode(), current.versionNumber());
        List<PlanComparison> comparisons = new ArrayList<>();
        for (Offer.OfferPlan plan : offer.plans()) {
            List<String> optional = QuoteRequests.optional(plan);
            List<String> options = current.options().stream().filter(optional::contains).toList();
            try {
                comparisons.add(new PlanComparison(plan.code(), plan.name(), salePrice(current, plan.code(), options), null));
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
        SalePrice fresh = salePrice(current, current.plan(), current.options());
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
        Quote issued = save(current.priced(fresh, actor.username()).issued(until, Instant.now(clock), actor.username()),
                current);
        Map<String, Object> details = priceDetails(issued.price());
        details.put("validUntil", until.toString());
        record("quote.issued", issued, actor, details);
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

    /** Abandonne un devis en brouillon, tarifé ou émis. */
    @Transactional
    public Quote cancel(Actor actor, UUID id, LongConsumer precondition) {
        actor.requireAnyRole(ROLES);
        Quote current = existing(id);
        precondition.accept(current.version());
        QuoteStatus before = current.effectiveStatus(today());
        requireState(current, "cancel", QuoteStatus.DRAFT, QuoteStatus.PRICED, QuoteStatus.ISSUED);
        Quote cancelled = save(current.cancelled(actor.username()), current);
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

    /** Actions permises au devis dans son état du jour. */
    public Set<String> allowedActions(Quote quote) {
        return switch (quote.effectiveStatus(today())) {
            case DRAFT -> Set.of("update", "price", "compare", "cancel");
            case PRICED -> Set.of("update", "price", "compare", "issue", "cancel");
            case ISSUED -> Set.of("compare", "revise", "cancel");
            case EXPIRED -> Set.of("revise");
            case SUPERSEDED, CANCELLED -> Set.of();
        };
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

    private SalePrice salePrice(Quote quote, String plan, List<String> options) {
        return offers.price(quote.productCode(), quote.versionNumber(),
                new SaleRequest(plan, options, quote.inputs(), quote.effectiveDate()));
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
            case ISSUED -> LocalizedMessage.of("émis", "issued");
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
