package com.skyrocket.core.docai;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.skyrocket.core.common.security.Actor;
import com.skyrocket.core.common.web.CursorPage;
import com.skyrocket.core.common.web.Languages;
import com.skyrocket.core.common.web.Link;
import com.skyrocket.kernel.error.BusinessException;
import com.skyrocket.kernel.error.ErrorCode;
import com.skyrocket.kernel.error.FieldViolation;
import com.skyrocket.kernel.error.LocalizedMessage;
import jakarta.servlet.http.HttpServletRequest;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** File de la console de revue des pièces (§7.7, contrat {@code docai.yaml}). */
@RestController
class DocumentReviewController {

    static final int DEFAULT_LIMIT = 50;
    static final int MAX_LIMIT = 100;

    private final DocumentReviews reviews;

    DocumentReviewController(DocumentReviews reviews) {
        this.reviews = reviews;
    }

    /** Élément de la file : pièce, dossier, client, consigne, échéance. */
    record ReviewView(UUID pieceId, UUID quoteId, String quoteReference, String partyName, String type, String label,
            String status, @JsonInclude(JsonInclude.Include.NON_NULL) String instruction, Instant uploadedAt,
            Instant queuedAt, Instant dueAt, boolean overdue, Map<String, Link> _links) {

        static ReviewView of(DocumentReviews.Review review, String language) {
            Piece piece = review.piece();
            Map<String, Link> links = new LinkedHashMap<>();
            links.put("self", new Link(DocaiViews.piece(piece.quoteId(), piece.id())));
            links.put("image", new Link(DocaiViews.piece(piece.quoteId(), piece.id()) + "/image"));
            links.put("review", new Link(DocumentReviews.link(review.quote().id(), piece.id())));
            return new ReviewView(piece.id(), review.quote().id(), review.quote().reference(), review.partyName(),
                    piece.type().name(), piece.type().label().in(language), piece.status().name(),
                    review.instruction() == null ? null : review.instruction().in(language), piece.uploadedAt(),
                    review.queuedAt(), review.dueAt(), review.overdue(), links);
        }
    }

    @GetMapping(path = "/api/v1/document-reviews", produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<CursorPage<ReviewView>> listDocumentReviews(@RequestParam(required = false) String kind,
            @RequestParam(required = false) String cursor, @RequestParam(required = false) Integer limit,
            HttpServletRequest request) {
        Actor actor = Actor.current();
        DocumentReviews.Kind wanted = kind(kind);
        CursorPage.Request page = CursorPage.Request.of(cursor, limit, DEFAULT_LIMIT, MAX_LIMIT);
        String language = Languages.resolve(request);
        List<DocumentReviews.Review> all = reviews.list(actor, wanted);
        Integer after = page.afterAs(Integer::valueOf);
        int from = after == null ? 0 : Math.max(0, after);
        List<Ranked> rows = new ArrayList<>();
        for (int position = from; position < all.size() && rows.size() < page.fetchSize(); position++) {
            rows.add(new Ranked(position + 1, all.get(position)));
        }
        CursorPage<Ranked> ranked = CursorPage.of(rows, page, row -> Integer.toString(row.position()), request);
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_LANGUAGE, language)
                .body(new CursorPage<>(ranked.items().stream().map(row -> ReviewView.of(row.review(), language))
                        .toList(), ranked.nextCursor(), ranked._links()));
    }

    private record Ranked(int position, DocumentReviews.Review review) {}

    private static DocumentReviews.Kind kind(String kind) {
        if (kind == null || kind.isBlank()) {
            return DocumentReviews.Kind.REVIEW;
        }
        try {
            return DocumentReviews.Kind.valueOf(kind);
        } catch (IllegalArgumentException e) {
            throw new BusinessException(ErrorCode.VALIDATION_FAILED, LocalizedMessage.of(
                    "Genre de file REVIEW ou AUDIT.", "Queue kind REVIEW or AUDIT."),
                    List.of(new FieldViolation("/kind", "INVALID_VALUE", LocalizedMessage.of(
                            "Genre de file REVIEW ou AUDIT.", "Queue kind REVIEW or AUDIT."))), List.of());
        }
    }
}
