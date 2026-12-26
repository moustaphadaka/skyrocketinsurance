package com.skyrocket.core.docai;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.skyrocket.core.common.security.Actor;
import com.skyrocket.core.common.web.Link;
import com.skyrocket.core.docai.checks.CheckResult;
import com.skyrocket.core.docai.checks.ExtractedField;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Représentations des pièces du dossier (contrat {@code docai.yaml}). */
final class DocaiViews {

    private DocaiViews() {}

    static String documents(UUID quoteId) {
        return "/api/v1/quotes/" + quoteId + "/documents";
    }

    static String piece(UUID quoteId, UUID pieceId) {
        return documents(quoteId) + "/" + pieceId;
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    record PolicyRef(String code, String version) {}

    @JsonInclude(JsonInclude.Include.NON_NULL)
    record QuoteDocumentsView(PolicyRef policy, boolean complete, List<RequirementView> requirements) {

        static QuoteDocumentsView of(UUID quoteId, QuoteDocuments documents, Actor actor, String language) {
            return new QuoteDocumentsView(
                    documents.policyCode() == null ? null
                            : new PolicyRef(documents.policyCode(), documents.policyVersion()),
                    documents.complete(),
                    documents.requirements().stream().map(requirement -> new RequirementView(
                            requirement.type().name(), requirement.type().label().in(language),
                            requirement.required(), requirement.piece() == null ? null
                                    : PieceView.of(quoteId, requirement.piece(), actor, language)))
                            .toList());
        }
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    record RequirementView(String type, String label, boolean required, PieceView piece) {}

    @JsonInclude(JsonInclude.Include.NON_NULL)
    record CheckView(String code, String outcome, String message) {}

    /** Audit d'une validation automatique : tirée, confirmée ou infirmée (avec motif, auteur et date). */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    record AuditView(String status, String reason, String auditedBy, Instant auditedAt, boolean afterIssue) {}

    /** Champ corrigé par un agent : valeur lue et valeur retenue (nulles si absentes). */
    record CorrectionView(String field, String before, String after) {}

    /** Contrôles rejoués sur une correction, sans effet. */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    record CheckPreviewView(String status, String instruction, List<CheckView> checks) {

        static CheckPreviewView of(DocumentPieces.CheckPreview preview, String language) {
            return new CheckPreviewView(preview.status().name(),
                    preview.instruction() == null ? null : preview.instruction().in(language),
                    preview.checks().stream().map((CheckResult check) -> new CheckView(check.code().name(),
                            check.outcome().name(), check.message() == null ? null : check.message().in(language)))
                            .toList());
        }
    }

    record FieldView(String name, String value, double confidence,
            @JsonInclude(JsonInclude.Include.NON_NULL) ExtractedField.Box box) {}

    @JsonInclude(JsonInclude.Include.NON_NULL)
    record PieceView(
            UUID id,
            String type,
            String label,
            String status,
            String fileName,
            String mediaType,
            long size,
            Instant uploadedAt,
            String uploadedBy,
            Instant decidedAt,
            String decidedBy,
            String instruction,
            String reason,
            List<CheckView> checks,
            List<FieldView> fields,
            List<CorrectionView> corrections,
            AuditView audit,
            long version,
            @JsonProperty("_links") Map<String, Link> links) {

        static PieceView of(UUID quoteId, Piece piece, Actor actor, String language) {
            PieceDecision decision = piece.decision();
            List<CheckView> checks = decision == null ? List.of() : decision.checks().stream()
                    .map((CheckResult check) -> new CheckView(check.code().name(), check.outcome().name(),
                            check.message() == null ? null : check.message().in(language)))
                    .toList();
            List<FieldView> fields = decision == null ? List.of() : decision.fields().entrySet().stream()
                    .map((Map.Entry<String, ExtractedField> field) -> new FieldView(field.getKey(),
                            field.getValue().value(), field.getValue().confidence(), field.getValue().box()))
                    .toList();
            Map<String, Link> links = new LinkedHashMap<>();
            String self = piece(quoteId, piece.id());
            links.put("self", new Link(self));
            if (DocumentPieces.canDecide(actor, piece)) {
                links.put("decide", new Link(self + "/decision"));
            }
            if (DocumentPieces.canAudit(actor, piece)) {
                links.put("audit", new Link(self + "/audit"));
            }
            return new PieceView(piece.id(), piece.type().name(), piece.type().label().in(language),
                    piece.status().name(), piece.fileName(), piece.mediaType(), piece.size(), piece.uploadedAt(),
                    piece.uploadedBy(), piece.decidedAt(), piece.decidedBy(),
                    decision == null || decision.instruction() == null ? null : decision.instruction().in(language),
                    decision == null ? null : decision.reason(), checks, fields,
                    decision == null ? List.of() : decision.corrections().stream()
                            .map(correction -> new CorrectionView(correction.field(), correction.before(),
                                    correction.after()))
                            .toList(),
                    piece.audit() == null ? null : new AuditView(piece.audit().status().name(),
                            piece.audit().reason(), piece.audit().auditedBy(), piece.audit().auditedAt(),
                            piece.audit().afterIssue()),
                    piece.version(), links);
        }
    }
}
