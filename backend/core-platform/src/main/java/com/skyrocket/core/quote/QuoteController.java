package com.skyrocket.core.quote;

import com.skyrocket.core.common.security.Actor;
import com.skyrocket.core.common.web.CursorPage;
import com.skyrocket.core.common.web.EntityTags;
import com.skyrocket.core.common.web.Languages;
import com.skyrocket.core.messaging.MessageChannel;
import com.skyrocket.core.org.OnBehalfRequest;
import com.skyrocket.core.party.PartyMatch;
import com.skyrocket.core.party.PartyService;
import com.skyrocket.core.product.ProductOffers;
import com.skyrocket.kernel.error.BusinessException;
import com.skyrocket.kernel.error.ErrorCode;
import com.skyrocket.kernel.error.FieldViolation;
import com.skyrocket.kernel.error.LocalizedMessage;
import jakarta.servlet.http.HttpServletRequest;
import java.net.URI;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.LongConsumer;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.JsonNode;

/** Devis (§5.1 étapes 5 et 7, §5.2, contrat {@code quote.yaml}). */
@RestController
class QuoteController {

    static final int DEFAULT_LIMIT = 50;
    static final int MAX_LIMIT = 200;
    static final int MAX_USER_AGENT = 300;

    private final QuoteService service;
    private final PartyService parties;
    private final ProductOffers offers;

    QuoteController(QuoteService service, PartyService parties, ProductOffers offers) {
        this.service = service;
        this.parties = parties;
        this.offers = offers;
    }

    @GetMapping(path = QuoteViews.QUOTES, produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<CursorPage<QuoteViews.QuoteSummaryView>> listQuotes(
            @RequestParam(required = false) UUID party,
            @RequestParam(required = false) List<String> status,
            @RequestParam(required = false) Boolean mine,
            @RequestParam(required = false) String cursor,
            @RequestParam(required = false) Integer limit,
            HttpServletRequest request) {
        Actor actor = Actor.current();
        CursorPage.Request page = CursorPage.Request.of(cursor, limit, DEFAULT_LIMIT, MAX_LIMIT);
        UUID after = page.afterAs(UUID::fromString);
        QuoteFilter filter = new QuoteFilter(party, statuses(status), Boolean.TRUE.equals(mine) ? actor.username() : null);
        List<Quote> rows = service.list(actor, filter, page.fetchSize(), after == null ? null : after.toString());
        CursorPage<Quote> fetched = CursorPage.of(rows, page, quote -> quote.id().toString(), request);
        String language = Languages.resolve(request);
        Map<UUID, PartyMatch> summaries = parties.summaries(actor, fetched.items().stream().map(Quote::partyId).toList());
        Map<String, String> names = new HashMap<>();
        List<QuoteViews.QuoteSummaryView> items = fetched.items().stream()
                .map(quote -> QuoteViews.QuoteSummaryView.of(quote, quote.effectiveStatus(service.today()),
                        QuoteViews.PartyRef.of(quote.partyId(), summaries.get(quote.partyId())),
                        product(quote, language, names)))
                .toList();
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_LANGUAGE, language)
                .body(new CursorPage<>(items, fetched.nextCursor(), fetched._links()));
    }

    @PostMapping(
            path = QuoteViews.QUOTES,
            consumes = MediaType.APPLICATION_JSON_VALUE,
            produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<QuoteViews.QuoteView> createQuote(@RequestBody QuoteInput body, HttpServletRequest request) {
        Quote created = service.create(Actor.current(), body);
        return created(created, request);
    }

    @GetMapping(path = QuoteViews.QUOTES + "/{id}", produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<QuoteViews.QuoteView> getQuote(@PathVariable UUID id, HttpServletRequest request) {
        return ok(service.find(Actor.current(), id), request);
    }

    @PutMapping(
            path = QuoteViews.QUOTES + "/{id}",
            consumes = MediaType.APPLICATION_JSON_VALUE,
            produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<QuoteViews.QuoteView> updateQuote(
            @PathVariable UUID id, @RequestBody QuoteInput body, HttpServletRequest request) {
        return ok(service.update(Actor.current(), id, body, ifMatch(request, id)), request);
    }

    @PostMapping(path = QuoteViews.QUOTES + "/{id}/pricing", produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<QuoteViews.QuoteView> priceQuote(@PathVariable UUID id, HttpServletRequest request) {
        return ok(service.price(Actor.current(), id, ifMatch(request, id)), request);
    }

    @PostMapping(path = QuoteViews.QUOTES + "/{id}/plan-comparisons", produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<QuoteViews.Items<QuoteViews.ComparisonView>> compareQuotePlans(
            @PathVariable UUID id, HttpServletRequest request) {
        String language = Languages.resolve(request);
        List<QuoteViews.ComparisonView> items = service.compare(Actor.current(), id).stream()
                .map(comparison -> QuoteViews.ComparisonView.of(comparison, language))
                .toList();
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_LANGUAGE, language)
                .body(QuoteViews.Items.of(items, QuoteViews.quote(id) + "/plan-comparisons"));
    }

    @PostMapping(path = QuoteViews.QUOTES + "/{id}/issue", produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<QuoteViews.QuoteView> issueQuote(@PathVariable UUID id, HttpServletRequest request) {
        return ok(service.issue(Actor.current(), id, ifMatch(request, id)), request);
    }

    @PostMapping(path = QuoteViews.QUOTES + "/{id}/referral-approval", produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<QuoteViews.QuoteView> approveQuoteReferral(
            @PathVariable UUID id, @RequestBody(required = false) JsonNode body, HttpServletRequest request) {
        return ok(service.approveReferral(Actor.current(), id, comment(body), OnBehalfRequest.from(body),
                ifMatch(request, id)), request);
    }

    @PostMapping(path = QuoteViews.QUOTES + "/{id}/referral-rejection", produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<QuoteViews.QuoteView> rejectQuoteReferral(
            @PathVariable UUID id, @RequestBody(required = false) JsonNode body, HttpServletRequest request) {
        return ok(service.rejectReferral(Actor.current(), id, comment(body), OnBehalfRequest.from(body),
                ifMatch(request, id)), request);
    }

    @PostMapping(path = QuoteViews.QUOTES + "/{id}/transfer", produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<QuoteViews.QuoteView> transferQuote(
            @PathVariable UUID id, @RequestBody(required = false) JsonNode body, HttpServletRequest request) {
        return ok(service.transfer(Actor.current(), id, text(body, "comment"), ifMatch(request, id)), request);
    }

    @PostMapping(path = QuoteViews.QUOTES + "/{id}/complement-request", produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<QuoteViews.QuoteView> requestQuoteComplement(
            @PathVariable UUID id, @RequestBody(required = false) JsonNode body, HttpServletRequest request) {
        return ok(service.requestComplement(Actor.current(), id, text(body, "message"), ifMatch(request, id)), request);
    }

    @PostMapping(path = QuoteViews.QUOTES + "/{id}/complement", produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<QuoteViews.QuoteView> sendQuoteComplement(
            @PathVariable UUID id, @RequestBody(required = false) JsonNode body, HttpServletRequest request) {
        return ok(service.sendComplement(Actor.current(), id, text(body, "message"), ifMatch(request, id)), request);
    }

    @PostMapping(path = QuoteViews.QUOTES + "/{id}/transfer-claim", produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<QuoteViews.QuoteView> claimQuoteTransfer(
            @PathVariable UUID id, @RequestBody(required = false) JsonNode body, HttpServletRequest request) {
        return ok(service.claimTransfer(Actor.current(), id, OnBehalfRequest.from(body), ifMatch(request, id)),
                request);
    }

    @PostMapping(path = QuoteViews.QUOTES + "/{id}/final-check", produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<QuoteViews.QuoteView> completeQuoteFinalCheck(@PathVariable UUID id, HttpServletRequest request) {
        return ok(service.finalCheck(Actor.current(), id, ifMatch(request, id)), request);
    }

    @PostMapping(path = QuoteViews.QUOTES + "/{id}/transfer-rejection", produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<QuoteViews.QuoteView> rejectQuoteTransfer(
            @PathVariable UUID id, @RequestBody(required = false) JsonNode body, HttpServletRequest request) {
        return ok(service.rejectTransfer(Actor.current(), id, text(body, "reason"), OnBehalfRequest.from(body),
                ifMatch(request, id)), request);
    }

    @PostMapping(path = QuoteViews.QUOTES + "/{id}/revisions", produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<QuoteViews.QuoteView> createQuoteRevision(@PathVariable UUID id, HttpServletRequest request) {
        return created(service.revise(Actor.current(), id, ifMatch(request, id)), request);
    }

    @GetMapping(path = QuoteViews.QUOTES + "/{id}/revisions", produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<QuoteViews.Items<QuoteViews.QuoteSummaryView>> getQuoteRevisions(
            @PathVariable UUID id, HttpServletRequest request) {
        Actor actor = Actor.current();
        List<Quote> revisions = service.revisions(actor, id);
        String language = Languages.resolve(request);
        Map<UUID, PartyMatch> summaries = parties.summaries(actor, revisions.stream().map(Quote::partyId).toList());
        Map<String, String> names = new HashMap<>();
        List<QuoteViews.QuoteSummaryView> items = revisions.stream()
                .map(quote -> QuoteViews.QuoteSummaryView.of(quote, quote.effectiveStatus(service.today()),
                        QuoteViews.PartyRef.of(quote.partyId(), summaries.get(quote.partyId())),
                        product(quote, language, names)))
                .toList();
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_LANGUAGE, language)
                .body(QuoteViews.Items.of(items, QuoteViews.quote(id) + "/revisions"));
    }

    @PostMapping(path = QuoteViews.QUOTES + "/{id}/cancellation", produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<QuoteViews.QuoteView> cancelQuote(@PathVariable UUID id, HttpServletRequest request) {
        return ok(service.cancel(Actor.current(), id, ifMatch(request, id)), request);
    }

    @GetMapping(path = QuoteViews.QUOTES + "/{id}/history", produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<QuoteViews.Items<QuoteViews.HistoryEntry>> getQuoteHistory(
            @PathVariable UUID id, HttpServletRequest request) {
        List<QuoteViews.HistoryEntry> items = service.history(Actor.current(), id).stream()
                .map(QuoteViews.HistoryEntry::of)
                .toList();
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_LANGUAGE, Languages.resolve(request))
                .body(QuoteViews.Items.of(items, QuoteViews.quote(id) + "/history"));
    }

    @PostMapping(path = QuoteViews.QUOTES + "/{id}/acceptance-request", produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<QuoteViews.QuoteView> requestQuoteAcceptance(
            @PathVariable UUID id, @RequestBody(required = false) JsonNode body, HttpServletRequest request) {
        return ok(service.requestAcceptance(Actor.current(), id, channel(body), context(request),
                ifMatch(request, id)), request);
    }

    @PostMapping(path = QuoteViews.QUOTES + "/{id}/acceptance", produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<QuoteViews.QuoteView> acceptQuote(
            @PathVariable UUID id, @RequestBody(required = false) JsonNode body, HttpServletRequest request) {
        OnBehalfRequest onBehalf = OnBehalfRequest.from(body);
        if (onBehalf != null) {
            return ok(service.acceptOnBehalf(Actor.current(), id, onBehalf, context(request), ifMatch(request, id)),
                    request);
        }
        JsonNode code = body == null ? null : body.get("code");
        return ok(service.accept(Actor.current(), id, code == null || !code.isString() ? null : code.asString(),
                context(request), ifMatch(request, id)), request);
    }

    @GetMapping(path = QuoteViews.QUOTES + "/{id}/evidence", produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<QuoteViews.EvidenceView> getQuoteEvidence(@PathVariable UUID id, HttpServletRequest request) {
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_LANGUAGE, Languages.resolve(request))
                .body(QuoteViews.EvidenceView.of(service.evidence(Actor.current(), id)));
    }

    /** Canal demandé ; null sans corps ni champ ; 400 sur {@code /channel} pour un canal inconnu. */
    private static MessageChannel channel(JsonNode body) {
        JsonNode value = body == null ? null : body.get("channel");
        if (value == null || value.isNull()) {
            return null;
        }
        String name = value.isString() ? value.asString() : value.toString();
        try {
            return MessageChannel.valueOf(name);
        } catch (IllegalArgumentException unknown) {
            throw new BusinessException(ErrorCode.VALIDATION_FAILED, LocalizedMessage.of(
                            "Canal inconnu : " + name + ".", "Unknown channel: " + name + "."),
                    List.of(new FieldViolation("/channel", "UNKNOWN_VALUE", LocalizedMessage.of(
                            "Valeur inconnue : " + name + " (attendu : SMS, WHATSAPP).",
                            "Unknown value: " + name + " (expected: SMS, WHATSAPP)."))),
                    List.of());
        }
    }

    /** Adresse IP et appareil de la requête pour le dossier de preuve ; l'appareil est tronqué à 300 caractères. */
    private static ClientContext context(HttpServletRequest request) {
        String agent = request.getHeader(HttpHeaders.USER_AGENT);
        return new ClientContext(request.getRemoteAddr(),
                agent == null ? null : agent.substring(0, Math.min(agent.length(), MAX_USER_AGENT)));
    }

    /** Commentaire de la décision ; null sans corps ou sans champ texte {@code comment}. */
    private static String comment(JsonNode body) {
        return text(body, "comment");
    }

    /** Champ texte du corps ; null s'il manque ou n'est pas une chaîne. */
    private static String text(JsonNode body, String field) {
        JsonNode value = body == null ? null : body.get(field);
        return value == null || !value.isString() ? null : value.asString();
    }

    private static LongConsumer ifMatch(HttpServletRequest request, UUID id) {
        return current -> EntityTags.requireMatch(request, current, QuoteViews.quote(id));
    }

    private ResponseEntity<QuoteViews.QuoteView> ok(Quote quote, HttpServletRequest request) {
        String language = Languages.resolve(request);
        return ResponseEntity.ok()
                .eTag(EntityTags.of(quote.version()))
                .header(HttpHeaders.CONTENT_LANGUAGE, language)
                .body(view(quote, language));
    }

    private ResponseEntity<QuoteViews.QuoteView> created(Quote quote, HttpServletRequest request) {
        String language = Languages.resolve(request);
        return ResponseEntity.created(URI.create(QuoteViews.quote(quote.id())))
                .eTag(EntityTags.of(quote.version()))
                .header(HttpHeaders.CONTENT_LANGUAGE, language)
                .body(view(quote, language));
    }

    private QuoteViews.QuoteView view(Quote quote, String language) {
        Actor actor = Actor.current();
        PartyMatch summary = parties.summaries(actor, List.of(quote.partyId())).get(quote.partyId());
        QuoteStatus status = quote.effectiveStatus(service.today());
        QuoteViews.AcceptanceState acceptance = status == QuoteStatus.ISSUED
                ? new QuoteViews.AcceptanceState(service.pendingAcceptance(quote),
                        service.acceptanceChannels(actor, quote), service.hasEvidence(quote))
                : new QuoteViews.AcceptanceState(Optional.empty(), null, service.hasEvidence(quote));
        return QuoteViews.QuoteView.of(quote, status, QuoteViews.PartyRef.of(quote.partyId(), summary),
                product(quote, language, new HashMap<>()), service.allowedActions(actor, quote), acceptance, language);
    }

    /** Produit du devis ; le nom est lu une fois par version et par réponse. */
    private QuoteViews.ProductRef product(Quote quote, String language, Map<String, String> names) {
        String key = quote.productCode() + " " + quote.versionNumber();
        String name = names.computeIfAbsent(key, ignored -> offers.productName(quote.productCode(), quote.versionNumber())
                .map(text -> text.in(language))
                .orElse(quote.productCode()));
        return new QuoteViews.ProductRef(quote.productCode(), name, quote.versionNumber());
    }

    /** États du filtre ; 400 sur {@code /status} pour un état inconnu. */
    private static Set<QuoteStatus> statuses(List<String> values) {
        if (values == null) {
            return Set.of();
        }
        Set<QuoteStatus> statuses = EnumSet.noneOf(QuoteStatus.class);
        for (String value : values) {
            for (String part : value.split(",")) {
                String name = part.strip();
                if (name.isEmpty()) {
                    continue;
                }
                try {
                    statuses.add(QuoteStatus.valueOf(name));
                } catch (IllegalArgumentException unknown) {
                    throw new BusinessException(ErrorCode.VALIDATION_FAILED, LocalizedMessage.of(
                                    "État de devis inconnu : " + name + ".", "Unknown quote status: " + name + "."),
                            List.of(new FieldViolation("/status", "UNKNOWN_VALUE", LocalizedMessage.of(
                                    "Valeur inconnue : " + name + " (attendu : DRAFT, PRICED, REFERRED, DECLINED,"
                                            + " ISSUED, ACCEPTED, SUPERSEDED, CANCELLED, EXPIRED).",
                                    "Unknown value: " + name + " (expected: DRAFT, PRICED, REFERRED, DECLINED,"
                                            + " ISSUED, ACCEPTED, SUPERSEDED, CANCELLED, EXPIRED)."))),
                            List.of());
                }
            }
        }
        return statuses;
    }
}
