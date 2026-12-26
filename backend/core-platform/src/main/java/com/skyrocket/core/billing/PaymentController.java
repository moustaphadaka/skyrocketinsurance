package com.skyrocket.core.billing;

import com.skyrocket.core.common.security.Actor;
import com.skyrocket.core.common.web.EntityTags;
import com.skyrocket.core.common.web.Link;
import com.skyrocket.kernel.error.BusinessException;
import com.skyrocket.kernel.error.ErrorCode;
import com.skyrocket.kernel.error.FieldViolation;
import com.skyrocket.kernel.error.LocalizedMessage;
import jakarta.servlet.http.HttpServletRequest;
import java.net.URI;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.JsonNode;

/** Demandes de paiement (§5.4, contrat {@code billing.yaml}). */
@RestController
class PaymentController {

    private final PaymentService service;

    PaymentController(PaymentService service) {
        this.service = service;
    }

    @GetMapping(path = PaymentViews.PAYMENTS, produces = MediaType.APPLICATION_JSON_VALUE)
    PaymentViews.PaymentListView getQuotePaymentRequests(@RequestParam UUID quoteId) {
        Actor actor = Actor.current();
        List<PaymentViews.PaymentView> items = service.list(actor, quoteId).stream()
                .map(request -> view(actor, request))
                .toList();
        Optional<PaymentService.Proposal> proposal = service.proposal(actor, quoteId);
        Map<String, Link> links = new LinkedHashMap<>();
        links.put("self", new Link(PaymentViews.PAYMENTS + "?quoteId=" + quoteId));
        proposal.ifPresent(any -> links.put("request", new Link(PaymentViews.PAYMENTS)));
        return new PaymentViews.PaymentListView(items, proposal.map(PaymentViews.ProposalView::of).orElse(null), links);
    }

    @PostMapping(
            path = PaymentViews.PAYMENTS,
            consumes = MediaType.APPLICATION_JSON_VALUE,
            produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<PaymentViews.PaymentView> requestPayment(@RequestBody JsonNode body) {
        Actor actor = Actor.current();
        PaymentRequest created = service.request(actor, quoteId(body), new PaymentInput(text(body, "method"),
                text(body, "payerPhone"), text(body, "externalReference"), text(body, "bankName"),
                text(body, "payerName")));
        return ResponseEntity.created(URI.create(PaymentViews.payment(created.id())))
                .eTag(EntityTags.of(created.version()))
                .body(view(actor, created));
    }

    @GetMapping(path = PaymentViews.PAYMENTS + "/{id}", produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<PaymentViews.PaymentView> getPaymentRequest(@PathVariable UUID id) {
        return ok(service.find(Actor.current(), id));
    }

    @PostMapping(path = PaymentViews.PAYMENTS + "/{id}/cancellation", produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<PaymentViews.PaymentView> cancelPaymentRequest(@PathVariable UUID id, HttpServletRequest request) {
        return ok(service.cancel(Actor.current(), id,
                current -> EntityTags.requireMatch(request, current, PaymentViews.payment(id))));
    }

    @PostMapping(path = PaymentViews.PAYMENTS + "/{id}/confirmation", produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<PaymentViews.PaymentView> confirmPaymentRequest(@PathVariable UUID id,
            @RequestBody(required = false) JsonNode body, HttpServletRequest request) {
        return ok(service.confirm(Actor.current(), id, text(body, "statementReference"),
                current -> EntityTags.requireMatch(request, current, PaymentViews.payment(id))));
    }

    @PostMapping(path = PaymentViews.PAYMENTS + "/{id}/rejection", produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<PaymentViews.PaymentView> rejectPaymentRequest(@PathVariable UUID id,
            @RequestBody(required = false) JsonNode body, HttpServletRequest request) {
        return ok(service.reject(Actor.current(), id, text(body, "reason"),
                current -> EntityTags.requireMatch(request, current, PaymentViews.payment(id))));
    }

    @PostMapping(path = PaymentViews.PAYMENTS + "/{id}/status-check", produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<PaymentViews.PaymentView> checkPaymentRequest(@PathVariable UUID id) {
        return ok(service.check(Actor.current(), id));
    }

    private ResponseEntity<PaymentViews.PaymentView> ok(PaymentRequest request) {
        return ResponseEntity.ok().eTag(EntityTags.of(request.version())).body(view(Actor.current(), request));
    }

    private PaymentViews.PaymentView view(Actor actor, PaymentRequest request) {
        return PaymentViews.PaymentView.of(request, request.effectiveStatus(Instant.now()),
                service.allowedActions(actor, request));
    }

    private static UUID quoteId(JsonNode body) {
        String value = text(body, "quoteId");
        try {
            if (value != null) {
                return UUID.fromString(value);
            }
        } catch (IllegalArgumentException invalid) {
            throw invalid("INVALID_FORMAT", "Identifiant de devis invalide.", "Invalid quote identifier.");
        }
        throw invalid("REQUIRED", "Champ obligatoire.", "Required field.");
    }

    private static BusinessException invalid(String code, String fr, String en) {
        return new BusinessException(ErrorCode.VALIDATION_FAILED, LocalizedMessage.of(
                        "La demande est invalide (1 erreur(s)) : voir errors.",
                        "The request is invalid (1 error(s)): see errors."),
                List.of(new FieldViolation("/quoteId", code, LocalizedMessage.of(fr, en))), List.of());
    }

    static String text(JsonNode body, String field) {
        JsonNode value = body == null ? null : body.get(field);
        return value == null || !value.isString() ? null : value.asString();
    }
}
