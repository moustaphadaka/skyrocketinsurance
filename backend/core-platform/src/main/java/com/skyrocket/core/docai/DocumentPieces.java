package com.skyrocket.core.docai;

import com.skyrocket.core.audit.AuditRecord;
import com.skyrocket.core.audit.AuditTrail;
import com.skyrocket.core.common.security.Actor;
import com.skyrocket.core.docai.checks.CheckCode;
import com.skyrocket.core.docai.checks.CheckResult;
import com.skyrocket.core.docai.policy.DecisionPolicies;
import com.skyrocket.core.docai.policy.DecisionPolicy;
import com.skyrocket.core.document.Documents;
import com.skyrocket.core.document.StoredDocument;
import com.skyrocket.core.quote.Quote;
import com.skyrocket.core.quote.QuoteService;
import com.skyrocket.core.quote.QuoteStatus;
import com.skyrocket.core.task.TaskKind;
import com.skyrocket.core.task.Tasks;
import com.skyrocket.kernel.error.BusinessException;
import com.skyrocket.kernel.error.ErrorCode;
import com.skyrocket.kernel.error.FieldViolation;
import com.skyrocket.kernel.error.LocalizedMessage;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.LongConsumer;
import java.util.stream.Collectors;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Pièces du dossier de souscription (§7.2) : exigences de la politique du produit, dépôt (stocké, en attente de
 * lecture, mis en file ; il remplace la pièce précédente du même type), consultation, décision d'un agent habilité sur
 * une pièce à vérifier ou refusée (§7.6) et verrou avant l'émission. Les pièces suivent le numéro du dossier : une
 * révision du devis garde ses pièces.
 */
@Service
public class DocumentPieces {

    static final String SUBJECT = "QUOTE";
    /** Sujet des tâches de revue : la pièce. */
    static final String PIECE_SUBJECT = "DOCUMENT_PIECE";
    static final Set<String> MEDIA_TYPES = Set.of("image/jpeg", "image/png", "application/pdf");
    private static final Set<QuoteStatus> OPEN = EnumSet.of(QuoteStatus.DRAFT, QuoteStatus.PRICED,
            QuoteStatus.REFERRED, QuoteStatus.ISSUED, QuoteStatus.ACCEPTED, QuoteStatus.TRANSFERRED,
            QuoteStatus.READY_TO_BIND);
    /** Rôles habilités à décider d'une pièce à la place de l'IA documentaire. */
    static final String[] DECIDERS = {"UNDERWRITER", "TENANT_ADMIN"};
    static final int REASON_MAX = 500;

    private final QuoteService quotes;
    private final DecisionPolicies policies;
    private final PieceRepository repository;
    private final Documents documents;
    private final AuditTrail audit;
    private final DocaiProperties properties;
    private final Tasks tasks;
    private final Clock clock = Clock.systemUTC();

    DocumentPieces(QuoteService quotes, DecisionPolicies policies, PieceRepository repository, Documents documents,
            AuditTrail audit, DocaiProperties properties, Tasks tasks) {
        this.tasks = tasks;
        this.quotes = quotes;
        this.policies = policies;
        this.repository = repository;
        this.documents = documents;
        this.audit = audit;
        this.properties = properties;
    }

    /** Pièces exigées pour le dossier du devis et leur état. */
    @Transactional(readOnly = true)
    public QuoteDocuments forQuote(Actor actor, UUID quoteId) {
        return view(quotes.find(actor, quoteId));
    }

    /**
     * Dépose une pièce : devis ouvert (409 {@code INVALID_STATE_TRANSITION} sinon), type prévu par la politique du
     * produit, photo JPEG ou PNG ou PDF, non vide et sous la taille maximale (400 {@code VALIDATION_FAILED} sinon).
     * La pièce courante du type est remplacée et sa tâche de revue fermée. Journal {@code document.uploaded} (type et
     * dossier ; ni nom de fichier ni contenu).
     */
    @Transactional
    public Piece upload(Actor actor, UUID quoteId, DocumentType type, String fileName, String mediaType, byte[] bytes) {
        Quote quote = quotes.find(actor, quoteId);
        QuoteStatus status = quote.effectiveStatus(quotes.today());
        if (!OPEN.contains(status)) {
            throw new BusinessException(ErrorCode.INVALID_STATE_TRANSITION, LocalizedMessage.of(
                    "Le devis " + quote.reference() + " est " + status.name() + " : ses pièces ne se déposent plus.",
                    "Quote " + quote.reference() + " is " + status.name() + ": its documents can no longer be"
                            + " uploaded."));
        }
        DecisionPolicy policy = policies.forProduct(quote.productCode())
                .filter(candidate -> candidate.rule(type).isPresent())
                .orElseThrow(() -> invalid("/type", "UNKNOWN_VALUE", LocalizedMessage.of(
                        "Cette pièce n'est pas demandée pour ce produit : " + type.label().fr() + ".",
                        "This document is not requested for this product: " + type.label().en() + ".")));
        String media = mediaType == null ? "" : mediaType.toLowerCase(Locale.ROOT).trim();
        if (!MEDIA_TYPES.contains(media)) {
            throw invalid("/file", "UNSUPPORTED_FORMAT", LocalizedMessage.of(
                    "Format non pris en charge : envoyez une photo JPEG ou PNG, ou un PDF.",
                    "Unsupported format: send a JPEG or PNG photo, or a PDF."));
        }
        if (bytes == null || bytes.length == 0) {
            throw invalid("/file", "REQUIRED", LocalizedMessage.of(
                    "Fichier vide : envoyez la photo ou le scan de la pièce.",
                    "Empty file: send the photo or scan of the document."));
        }
        long max = properties.maxFileSize().toBytes();
        if (bytes.length > max) {
            long megabytes = properties.maxFileSize().toMegabytes();
            throw invalid("/file", "TOO_LARGE", LocalizedMessage.of(
                    "Fichier trop volumineux : " + megabytes + " Mo au plus.",
                    "File too large: " + megabytes + " MB at most."));
        }
        Instant now = clock.instant();
        repository.lockDossier(quote.number());
        for (UUID replaced : repository.supersede(quote.number(), type)) {
            tasks.closeFor(PIECE_SUBJECT, replaced, Set.of(TaskKind.DOCUMENT_REVIEW), PieceStatus.SUPERSEDED.name(),
                    actor);
        }
        StoredDocument stored = documents.store(SUBJECT, quote.id(), "PIECE_" + type.name(), storedName(type, media),
                media, bytes, now, actor.username());
        Piece piece = repository.insert(new Piece(null, quote.number(), quote.id(), type, stored.id(),
                originalName(fileName), media, bytes.length, stored.sha256(), PieceStatus.PENDING, policy.code(),
                policy.version(), now, actor.username(), null, null, null, 0));
        repository.enqueue(piece.id(), now);
        audit.record(new AuditRecord("document.uploaded", SUBJECT, quote.id(), quote.reference(), actor,
                Map.of("type", type.name(), "quoteNumber", quote.number(), "pieceId", piece.id().toString())));
        return piece;
    }

    /** Pièce du dossier du devis (404 si elle n'appartient pas à ce dossier). */
    @Transactional(readOnly = true)
    public Piece find(Actor actor, UUID quoteId, UUID pieceId) {
        Quote quote = quotes.find(actor, quoteId);
        return repository.find(pieceId)
                .filter(piece -> piece.quoteNumber().equals(quote.number()))
                .orElseThrow(() -> notFound(quote));
    }

    /** Image de revue d'une pièce : JPEG normalisé envoyé au modèle, dans le repère de ses zones. */
    public record ReviewImage(DocumentType type, byte[] jpeg) {}

    /**
     * Image de revue (§7.7) : le JPEG normalisé recalculé depuis l'original, jamais le fichier déposé. Rôles
     * UNDERWRITER ou TENANT_ADMIN (403), pièce du dossier (404), image décodable (404 sinon) ; journal
     * {@code document.viewed}.
     */
    @Transactional
    public ReviewImage reviewImage(Actor actor, UUID quoteId, UUID pieceId) {
        actor.requireAnyRole(DECIDERS);
        Quote quote = quotes.find(actor, quoteId);
        Piece piece = repository.find(pieceId)
                .filter(candidate -> candidate.quoteNumber().equals(quote.number()))
                .orElseThrow(() -> notFound(quote));
        QualityReport report = ImageQuality.assess(documents.content(piece.documentId()).orElse(new byte[0]),
                piece.mediaType());
        if (!report.decodable() || report.normalizedJpeg() == null) {
            throw new BusinessException(ErrorCode.RESOURCE_NOT_FOUND, LocalizedMessage.of(
                    "Image de la pièce indisponible.", "Document image unavailable."));
        }
        audit.record(new AuditRecord("document.viewed", SUBJECT, quote.id(), quote.reference(), actor, Map.of(
                "type", piece.type().name(), "pieceId", piece.id().toString())));
        return new ReviewImage(piece.type(), report.normalizedJpeg());
    }

    /**
     * Décision d'un agent sur une pièce à vérifier, ou refusée par l'IA (forçage, §7.6) : rôles UNDERWRITER ou
     * TENANT_ADMIN (403), pièce du dossier (404), version attendue ({@code precondition} : 428 ou 412), pièce
     * {@code TO_REVIEW} ou {@code REJECTED} (409), décision {@code VALIDATED} ou {@code REJECTED} et motif de 1 à 500
     * caractères (400). Le contrôle {@code HUMAN} s'ajoute aux contrôles de l'IA ; la tâche {@code DOCUMENT_REVIEW}
     * de la pièce se ferme ; journal {@code document.decided}.
     */
    @Transactional
    public Piece decide(Actor actor, UUID quoteId, UUID pieceId, PieceStatus decision, String reason,
            LongConsumer precondition) {
        actor.requireAnyRole(DECIDERS);
        Quote quote = quotes.find(actor, quoteId);
        repository.lockDossier(quote.number());
        Piece piece = repository.findForUpdate(pieceId)
                .filter(candidate -> candidate.quoteNumber().equals(quote.number()))
                .orElseThrow(() -> notFound(quote));
        precondition.accept(piece.version());
        if (!decidable(piece.status())) {
            throw new BusinessException(ErrorCode.INVALID_STATE_TRANSITION, LocalizedMessage.of(
                    "La pièce « " + piece.type().label().fr() + " » est " + piece.status().name()
                            + " : seule une pièce à vérifier ou refusée se décide.",
                    "The document \"" + piece.type().label().en() + "\" is " + piece.status().name()
                            + ": only a document to check or rejected can be decided."));
        }
        List<FieldViolation> violations = new ArrayList<>();
        if (decision != PieceStatus.VALIDATED && decision != PieceStatus.REJECTED) {
            violations.add(new FieldViolation("/decision", "INVALID_VALUE", LocalizedMessage.of(
                    "Décision VALIDATED ou REJECTED.", "Decision VALIDATED or REJECTED.")));
        }
        String motive = reason == null ? "" : reason.strip();
        if (motive.isEmpty() || motive.length() > REASON_MAX) {
            violations.add(new FieldViolation("/reason", motive.isEmpty() ? "REQUIRED" : "TOO_LONG",
                    LocalizedMessage.of("Motif de 1 à " + REASON_MAX + " caractères.",
                            "Reason of 1 to " + REASON_MAX + " characters.")));
        }
        if (!violations.isEmpty()) {
            throw new BusinessException(ErrorCode.VALIDATION_FAILED, LocalizedMessage.of(
                    "La décision doit être VALIDATED ou REJECTED, avec un motif de 1 à " + REASON_MAX + " caractères.",
                    "The decision must be VALIDATED or REJECTED, with a reason of 1 to " + REASON_MAX
                            + " characters."), violations, List.of());
        }
        boolean validated = decision == PieceStatus.VALIDATED;
        LocalizedMessage human = validated
                ? LocalizedMessage.of("Validée par " + actor.username() + " : " + motive,
                        "Validated by " + actor.username() + ": " + motive)
                : LocalizedMessage.of("Refusée par " + actor.username() + " : " + motive,
                        "Rejected by " + actor.username() + ": " + motive);
        PieceDecision previous = piece.decision();
        List<CheckResult> checks = new ArrayList<>(previous == null ? List.of() : previous.checks());
        checks.add(new CheckResult(CheckCode.HUMAN,
                validated ? CheckResult.Outcome.PASSED : CheckResult.Outcome.FAILED, human));
        PieceDecision recorded = previous == null
                ? new PieceDecision(checks, validated ? null : human, Map.of(), null, null, null, 0, 0, 0, motive)
                : new PieceDecision(checks, validated ? null : human, previous.fields(), previous.model(),
                        previous.promptVersion(), previous.schemaVersion(), previous.latencyMs(),
                        previous.inputTokens(), previous.outputTokens(), motive);
        Instant now = clock.instant();
        repository.decide(piece.id(), piece.version(), piece.status(), decision, recorded, now, actor.username(),
                piece.policyCode(), piece.policyVersion());
        tasks.closeFor(PIECE_SUBJECT, piece.id(), Set.of(TaskKind.DOCUMENT_REVIEW), decision.name(), actor);
        audit.record(new AuditRecord("document.decided", SUBJECT, quote.id(), quote.reference(), actor, Map.of(
                "type", piece.type().name(), "pieceId", piece.id().toString(), "from", piece.status().name(),
                "decision", decision.name())));
        return repository.find(piece.id()).orElseThrow();
    }

    /** Vrai si l'acteur peut décider de la pièce : rôle habilité et pièce à vérifier ou refusée. */
    public static boolean canDecide(Actor actor, Piece piece) {
        return decidable(piece.status()) && (actor.has(DECIDERS[0]) || actor.has(DECIDERS[1]));
    }

    private static boolean decidable(PieceStatus status) {
        return status == PieceStatus.TO_REVIEW || status == PieceStatus.REJECTED;
    }

    private static BusinessException notFound(Quote quote) {
        return new BusinessException(ErrorCode.RESOURCE_NOT_FOUND, LocalizedMessage.of(
                "Pièce introuvable dans le dossier " + quote.number() + ".",
                "Document not found in dossier " + quote.number() + "."));
    }

    /**
     * Verrou avant l'émission : 409 {@code DOCUMENTS_INCOMPLETE} si une pièce obligatoire manque ou n'est pas validée.
     * S'exécute dans la transaction de l'appelant.
     */
    public void requireComplete(Quote quote) {
        QuoteDocuments view = view(quote);
        if (view.complete()) {
            return;
        }
        List<DocumentType> missing = view.requirements().stream().filter(QuoteDocuments.Requirement::missing)
                .map(QuoteDocuments.Requirement::type).toList();
        throw new BusinessException(ErrorCode.DOCUMENTS_INCOMPLETE, LocalizedMessage.of(
                "Pièces à valider avant l'émission du devis " + quote.reference() + " : " + labels(missing, "fr")
                        + ".",
                "Documents to validate before issuing quote " + quote.reference() + ": " + labels(missing, "en")
                        + "."));
    }

    QuoteDocuments view(Quote quote) {
        Optional<DecisionPolicy> found = policies.forProduct(quote.productCode());
        if (found.isEmpty()) {
            return QuoteDocuments.none();
        }
        DecisionPolicy policy = found.get();
        List<Piece> pieces = repository.forDossier(quote.number());
        List<QuoteDocuments.Requirement> requirements = new ArrayList<>();
        for (var rule : policy.documents()) {
            Piece current = pieces.stream()
                    .filter(piece -> piece.type() == rule.type() && piece.status() != PieceStatus.SUPERSEDED)
                    .findFirst().orElse(null);
            requirements.add(new QuoteDocuments.Requirement(rule.type(), rule.required(), current));
        }
        boolean complete = requirements.stream().noneMatch(QuoteDocuments.Requirement::missing);
        return new QuoteDocuments(policy.code(), policy.version(), complete, requirements);
    }

    private static String labels(List<DocumentType> types, String language) {
        return types.stream().map(type -> type.label().in(language)).collect(Collectors.joining(", "));
    }

    private static BusinessException invalid(String pointer, String code, LocalizedMessage message) {
        return new BusinessException(ErrorCode.VALIDATION_FAILED, message,
                List.of(new FieldViolation(pointer, code, message)), List.of());
    }

    /** Nom du fichier stocké, sans donnée personnelle : {@code piece-identity.jpg}. */
    private static String storedName(DocumentType type, String mediaType) {
        String extension = switch (mediaType) {
            case "image/png" -> "png";
            case "application/pdf" -> "pdf";
            default -> "jpg";
        };
        return "piece-" + type.name().toLowerCase(Locale.ROOT).replace('_', '-') + "." + extension;
    }

    /** Nom d'origine sans chemin, borné à 255 caractères ; « piece » s'il est vide. */
    private static String originalName(String fileName) {
        if (fileName == null) {
            return "piece";
        }
        String name = fileName.substring(Math.max(fileName.lastIndexOf('/'), fileName.lastIndexOf('\\')) + 1)
                .replaceAll("\\p{Cntrl}", "").trim();
        if (name.isEmpty()) {
            return "piece";
        }
        return name.length() > 255 ? name.substring(0, 255) : name;
    }
}
