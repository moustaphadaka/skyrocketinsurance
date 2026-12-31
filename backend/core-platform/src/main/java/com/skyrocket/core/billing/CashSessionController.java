package com.skyrocket.core.billing;

import com.skyrocket.core.common.security.Actor;
import com.skyrocket.core.common.web.CursorPage;
import com.skyrocket.core.common.web.EntityTags;
import com.skyrocket.core.org.OnBehalfRequest;
import com.skyrocket.kernel.error.BusinessException;
import com.skyrocket.kernel.error.ErrorCode;
import com.skyrocket.kernel.error.FieldViolation;
import com.skyrocket.kernel.error.LocalizedMessage;
import jakarta.servlet.http.HttpServletRequest;
import java.math.BigDecimal;
import java.net.URI;
import java.util.List;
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

/** Sessions de caisse agence (contrat {@code billing.yaml}, ADR-0037). */
@RestController
class CashSessionController {

    private static final int DEFAULT_LIMIT = 50;
    private static final int MAX_LIMIT = 200;

    private final CashDesk desk;

    CashSessionController(CashDesk desk) {
        this.desk = desk;
    }

    @PostMapping(
            path = CashViews.SESSIONS,
            consumes = MediaType.APPLICATION_JSON_VALUE,
            produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<CashViews.CashSessionView> createCashSession(@RequestBody JsonNode body) {
        Actor actor = Actor.current();
        CashSession opened = desk.open(actor, amount(body, "openingFloat"));
        return ResponseEntity.created(URI.create(CashViews.session(opened.id())))
                .eTag(EntityTags.of(opened.version()))
                .body(CashViews.CashSessionView.of(opened, desk.allowedActions(actor, opened), List.of()));
    }

    @GetMapping(path = CashViews.SESSIONS, produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<CursorPage<CashViews.CashSessionView>> listCashSessions(
            @RequestParam(required = false) String status,
            @RequestParam(required = false) Boolean mine,
            @RequestParam(required = false) String cursor,
            @RequestParam(required = false) Integer limit,
            HttpServletRequest request) {
        CashSessionStatus wanted = status(status);
        CursorPage.Request page = CursorPage.Request.of(cursor, limit, DEFAULT_LIMIT, MAX_LIMIT);
        Actor actor = Actor.current();
        List<CashSession> rows = desk.list(actor, wanted, Boolean.TRUE.equals(mine), page.afterAs(UUID::fromString),
                page.fetchSize());
        CursorPage<CashSession> sessions = CursorPage.of(rows, page, session -> session.id().toString(), request);
        return ResponseEntity.ok(new CursorPage<>(
                sessions.items().stream()
                        .map(session -> CashViews.CashSessionView.of(session, desk.allowedActions(actor, session), null))
                        .toList(),
                sessions.nextCursor(),
                sessions._links()));
    }

    @GetMapping(path = CashViews.SESSIONS + "/{id}", produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<CashViews.CashSessionView> getCashSession(@PathVariable UUID id) {
        return ok(desk.find(Actor.current(), id));
    }

    @PostMapping(path = CashViews.SESSIONS + "/{id}/closure", produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<CashViews.CashSessionView> closeCashSession(@PathVariable UUID id,
            @RequestBody(required = false) JsonNode body, HttpServletRequest request) {
        BigDecimal counted = amount(body, "countedAmount");
        return ok(desk.close(Actor.current(), id, counted, PaymentController.text(body, "justification"),
                PaymentController.text(body, "depositReference"),
                current -> EntityTags.requireMatch(request, current, CashViews.session(id))));
    }

    @PostMapping(path = CashViews.SESSIONS + "/{id}/approval", produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<CashViews.CashSessionView> approveCashSession(@PathVariable UUID id,
            @RequestBody(required = false) JsonNode body, HttpServletRequest request) {
        return ok(desk.approve(Actor.current(), id, PaymentController.text(body, "comment"), OnBehalfRequest.from(body),
                current -> EntityTags.requireMatch(request, current, CashViews.session(id))));
    }

    private ResponseEntity<CashViews.CashSessionView> ok(CashSession session) {
        Actor actor = Actor.current();
        return ResponseEntity.ok().eTag(EntityTags.of(session.version()))
                .body(CashViews.CashSessionView.of(session, desk.allowedActions(actor, session),
                        desk.receipts(actor, session)));
    }

    /** Montant JSON (nombre) ; absent : {@code null}, laissé au service ; autre type : 400 sous le champ. */
    private static BigDecimal amount(JsonNode body, String field) {
        JsonNode value = body == null ? null : body.get(field);
        if (value == null || value.isNull()) {
            return null;
        }
        if (!value.isNumber()) {
            throw invalid("/" + field, "INVALID_FORMAT", LocalizedMessage.of(
                    "Montant attendu (nombre).", "Amount expected (number)."));
        }
        return value.decimalValue();
    }

    private static CashSessionStatus status(String status) {
        if (status == null || status.isBlank()) {
            return null;
        }
        try {
            return CashSessionStatus.valueOf(status);
        } catch (IllegalArgumentException unknown) {
            throw invalid("/status", "INVALID_VALUE", LocalizedMessage.of(
                    "État inconnu (OPEN, CLOSED ou APPROVED).", "Unknown status (OPEN, CLOSED or APPROVED)."));
        }
    }

    private static BusinessException invalid(String pointer, String code, LocalizedMessage message) {
        return new BusinessException(ErrorCode.VALIDATION_FAILED, LocalizedMessage.of(
                        "La demande est invalide (1 erreur(s)) : voir errors.",
                        "The request is invalid (1 error(s)): see errors."),
                List.of(new FieldViolation(pointer, code, message)), List.of());
    }
}
