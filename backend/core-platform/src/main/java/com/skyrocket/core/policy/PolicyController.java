package com.skyrocket.core.policy;

import com.skyrocket.core.common.security.Actor;
import com.skyrocket.core.common.web.CursorPage;
import com.skyrocket.core.common.web.EntityTags;
import com.skyrocket.core.common.web.Languages;
import com.skyrocket.core.product.ProductOffers;
import jakarta.servlet.http.HttpServletRequest;
import java.net.URI;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Émission et lecture des contrats (§5.6, contrat {@code policy.yaml}). */
@RestController
class PolicyController {

    static final int DEFAULT_LIMIT = 50;
    static final int MAX_LIMIT = 200;

    private final PolicyService service;
    private final ProductOffers offers;

    PolicyController(PolicyService service, ProductOffers offers) {
        this.service = service;
        this.offers = offers;
    }

    @PostMapping(path = "/api/v1/quotes/{id}/bind", produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<PolicyViews.PolicyView> bindQuote(@PathVariable UUID id, HttpServletRequest request) {
        Actor actor = Actor.current();
        Policy policy = service.bind(actor, id,
                current -> EntityTags.requireMatch(request, current, "/api/v1/quotes/" + id));
        return ResponseEntity.created(URI.create(PolicyViews.policy(policy.id())))
                .eTag(EntityTags.of(policy.version()))
                .body(view(actor, policy, Languages.resolve(request)));
    }

    @GetMapping(path = PolicyViews.POLICIES, produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<CursorPage<PolicyViews.PolicySummaryView>> listPolicies(
            @RequestParam(required = false) UUID partyId,
            @RequestParam(required = false) UUID quoteId,
            @RequestParam(required = false) String cursor,
            @RequestParam(required = false) Integer limit,
            HttpServletRequest request) {
        CursorPage.Request page = CursorPage.Request.of(cursor, limit, DEFAULT_LIMIT, MAX_LIMIT);
        String after = page.afterAs(value -> UUID.fromString(value).toString());
        List<PolicySummary> rows = service.list(Actor.current(), new PolicyFilter(partyId, quoteId), page.fetchSize(),
                after);
        CursorPage<PolicySummary> policies = CursorPage.of(rows, page, policy -> policy.id().toString(), request);
        String language = Languages.resolve(request);
        Map<String, String> names = new HashMap<>();
        return ResponseEntity.ok(new CursorPage<>(
                policies.items().stream()
                        .map(policy -> PolicyViews.PolicySummaryView.of(policy,
                                policy.effectiveStatus(service.today()),
                                productName(policy.productCode(), policy.versionNumber(), language, names)))
                        .toList(),
                policies.nextCursor(),
                policies._links()));
    }

    @GetMapping(path = PolicyViews.POLICIES + "/{id}", produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<PolicyViews.PolicyView> getPolicy(@PathVariable UUID id, HttpServletRequest request) {
        Actor actor = Actor.current();
        Policy policy = service.find(actor, id);
        return ResponseEntity.ok()
                .eTag(EntityTags.of(policy.version()))
                .body(view(actor, policy, Languages.resolve(request)));
    }

    @GetMapping(path = PolicyViews.POLICIES + "/{id}/documents/{documentId}", produces = MediaType.APPLICATION_PDF_VALUE)
    ResponseEntity<byte[]> getPolicyDocument(@PathVariable UUID id, @PathVariable UUID documentId) {
        PolicyDocument document = service.document(Actor.current(), id, documentId);
        return ResponseEntity.ok()
                .contentType(MediaType.parseMediaType(document.document().mediaType()))
                .header(HttpHeaders.CONTENT_DISPOSITION,
                        ContentDisposition.attachment().filename(document.document().fileName()).build().toString())
                .body(document.content());
    }

    private PolicyViews.PolicyView view(Actor actor, Policy policy, String language) {
        return PolicyViews.PolicyView.of(policy, policy.effectiveStatus(service.today()),
                productName(policy.productCode(), policy.versionNumber(), language, new HashMap<>()),
                service.invoices(actor, policy.id()), service.documents(actor, policy.id()));
    }

    /** Nom du produit dans la langue de la réponse, lu une fois par version ; le code à défaut. */
    private String productName(String code, String version, String language, Map<String, String> names) {
        return names.computeIfAbsent(code + " " + version, ignored -> offers.productName(code, version)
                .map(text -> text.in(language))
                .orElse(code));
    }
}
