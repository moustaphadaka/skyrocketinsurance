package com.skyrocket.core.docai;

import com.skyrocket.core.common.security.Actor;
import com.skyrocket.core.common.web.EntityTags;
import com.skyrocket.core.common.web.Languages;
import com.skyrocket.kernel.error.BusinessException;
import com.skyrocket.kernel.error.ErrorCode;
import com.skyrocket.kernel.error.FieldViolation;
import com.skyrocket.kernel.error.LocalizedMessage;
import jakarta.servlet.http.HttpServletRequest;
import java.io.IOException;
import java.net.URI;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.CacheControl;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;
import tools.jackson.databind.JsonNode;

/** Pièces du dossier de souscription (§7.2 à §7.6, contrat {@code docai.yaml}). */
@RestController
class DocaiController {

    private final DocumentPieces pieces;

    DocaiController(DocumentPieces pieces) {
        this.pieces = pieces;
    }

    @GetMapping(path = "/api/v1/quotes/{id}/documents", produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<DocaiViews.QuoteDocumentsView> getQuoteDocuments(@PathVariable UUID id,
            HttpServletRequest request) {
        Actor actor = Actor.current();
        String language = Languages.resolve(request);
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_LANGUAGE, language)
                .body(DocaiViews.QuoteDocumentsView.of(id, pieces.forQuote(actor, id), actor, language));
    }

    @PostMapping(path = "/api/v1/quotes/{id}/documents", consumes = MediaType.MULTIPART_FORM_DATA_VALUE,
            produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<DocaiViews.PieceView> uploadQuoteDocument(@PathVariable UUID id,
            @RequestParam("type") String type, @RequestParam("file") MultipartFile file, HttpServletRequest request)
            throws IOException {
        Actor actor = Actor.current();
        Piece piece = pieces.upload(actor, id, documentType(type), file.getOriginalFilename(), file.getContentType(),
                file.getBytes());
        String language = Languages.resolve(request);
        return ResponseEntity.status(HttpStatus.ACCEPTED)
                .location(URI.create(DocaiViews.piece(id, piece.id())))
                .eTag(EntityTags.of(piece.version()))
                .header(HttpHeaders.CONTENT_LANGUAGE, language)
                .body(DocaiViews.PieceView.of(id, piece, actor, language));
    }

    @GetMapping(path = "/api/v1/quotes/{id}/documents/{pieceId}", produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<DocaiViews.PieceView> getQuoteDocument(@PathVariable UUID id, @PathVariable UUID pieceId,
            HttpServletRequest request) {
        Actor actor = Actor.current();
        return ok(id, pieces.find(actor, id, pieceId), actor, request);
    }

    @GetMapping(path = "/api/v1/quotes/{id}/documents/{pieceId}/image", produces = MediaType.IMAGE_JPEG_VALUE)
    ResponseEntity<byte[]> getQuoteDocumentImage(@PathVariable UUID id, @PathVariable UUID pieceId) {
        DocumentPieces.ReviewImage image = pieces.reviewImage(Actor.current(), id, pieceId);
        return ResponseEntity.ok()
                .contentType(MediaType.IMAGE_JPEG)
                .cacheControl(CacheControl.noStore())
                .header("X-Content-Type-Options", "nosniff")
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.inline()
                        .filename("piece-" + image.type().name().toLowerCase(Locale.ROOT).replace('_', '-') + ".jpg")
                        .build().toString())
                .body(image.jpeg());
    }

    @PostMapping(path = "/api/v1/quotes/{id}/documents/{pieceId}/audit",
            consumes = MediaType.APPLICATION_JSON_VALUE, produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<DocaiViews.PieceView> auditQuoteDocument(@PathVariable UUID id, @PathVariable UUID pieceId,
            @RequestBody JsonNode body, HttpServletRequest request) {
        Actor actor = Actor.current();
        Piece audited = pieces.audit(actor, id, pieceId, text(body, "outcome"), text(body, "reason"),
                current -> EntityTags.requireMatch(request, current, DocaiViews.piece(id, pieceId)));
        return ok(id, audited, actor, request);
    }

    @PostMapping(path = "/api/v1/quotes/{id}/documents/{pieceId}/checks",
            consumes = MediaType.APPLICATION_JSON_VALUE, produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<DocaiViews.CheckPreviewView> checkQuoteDocument(@PathVariable UUID id, @PathVariable UUID pieceId,
            @RequestBody JsonNode body, HttpServletRequest request) {
        DocumentPieces.CheckPreview preview = pieces.check(Actor.current(), id, pieceId, corrections(body));
        String language = Languages.resolve(request);
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_LANGUAGE, language)
                .body(DocaiViews.CheckPreviewView.of(preview, language));
    }

    @PostMapping(path = "/api/v1/quotes/{id}/documents/{pieceId}/decision",
            consumes = MediaType.APPLICATION_JSON_VALUE, produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<DocaiViews.PieceView> decideQuoteDocument(@PathVariable UUID id, @PathVariable UUID pieceId,
            @RequestBody JsonNode body, HttpServletRequest request) {
        Actor actor = Actor.current();
        PieceStatus decision = switch (text(body, "decision")) {
            case "VALIDATED" -> PieceStatus.VALIDATED;
            case "REJECTED" -> PieceStatus.REJECTED;
            case null, default -> null;
        };
        Piece decided = pieces.decide(actor, id, pieceId, decision, text(body, "reason"), corrections(body),
                current -> EntityTags.requireMatch(request, current, DocaiViews.piece(id, pieceId)));
        return ok(id, decided, actor, request);
    }

    private static ResponseEntity<DocaiViews.PieceView> ok(UUID quoteId, Piece piece, Actor actor,
            HttpServletRequest request) {
        String language = Languages.resolve(request);
        return ResponseEntity.ok()
                .eTag(EntityTags.of(piece.version()))
                .header(HttpHeaders.CONTENT_LANGUAGE, language)
                .body(DocaiViews.PieceView.of(quoteId, piece, actor, language));
    }

    /** Corrections {@code {champ: valeur|null}} du corps ; objet vide si absentes ; 400 si elles sont mal formées. */
    private static Map<String, String> corrections(JsonNode body) {
        JsonNode node = body == null ? null : body.get("corrections");
        if (node == null || node.isNull()) {
            return Map.of();
        }
        LocalizedMessage message = LocalizedMessage.of(
                "Corrections attendues sous la forme {champ: valeur texte ou null}.",
                "Corrections expected as {field: text value or null}.");
        if (!node.isObject()) {
            throw new BusinessException(ErrorCode.VALIDATION_FAILED, message,
                    List.of(new FieldViolation("/corrections", "INVALID_FORMAT", message)), List.of());
        }
        Map<String, String> corrections = new LinkedHashMap<>();
        for (String name : node.propertyNames()) {
            JsonNode value = node.get(name);
            if (!value.isNull() && !value.isString()) {
                throw new BusinessException(ErrorCode.VALIDATION_FAILED, message,
                        List.of(new FieldViolation("/corrections/" + name, "INVALID_FORMAT", message)), List.of());
            }
            corrections.put(name, value.isNull() ? null : value.asString());
        }
        return corrections;
    }

    private static String text(JsonNode body, String name) {
        JsonNode node = body == null ? null : body.get(name);
        return node != null && node.isString() ? node.asString() : null;
    }

    private static DocumentType documentType(String type) {
        for (DocumentType candidate : DocumentType.values()) {
            if (candidate.name().equals(type)) {
                return candidate;
            }
        }
        LocalizedMessage message = LocalizedMessage.of(
                "Type de pièce inconnu : IDENTITY, DRIVING_LICENCE, VEHICLE_REGISTRATION ou VEHICLE_PHOTO.",
                "Unknown document type: IDENTITY, DRIVING_LICENCE, VEHICLE_REGISTRATION or VEHICLE_PHOTO.");
        throw new BusinessException(ErrorCode.VALIDATION_FAILED, message,
                List.of(new FieldViolation("/type", "UNKNOWN_VALUE", message)), List.of());
    }
}
