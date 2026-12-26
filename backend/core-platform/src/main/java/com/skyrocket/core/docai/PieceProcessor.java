package com.skyrocket.core.docai;

import com.skyrocket.core.audit.AuditRecord;
import com.skyrocket.core.audit.AuditTrail;
import com.skyrocket.core.common.security.Actor;
import com.skyrocket.core.docai.checks.CheckCode;
import com.skyrocket.core.docai.checks.CheckResult;
import com.skyrocket.core.docai.checks.Decision;
import com.skyrocket.core.docai.checks.DecisionEngine;
import com.skyrocket.core.docai.checks.DossierContext;
import com.skyrocket.core.docai.checks.Extraction;
import com.skyrocket.core.docai.checks.Instructions;
import com.skyrocket.core.docai.checks.NameMatcher;
import com.skyrocket.core.docai.checks.NameVariants;
import com.skyrocket.core.docai.checks.PieceChecks;
import com.skyrocket.core.docai.policy.DecisionPolicies;
import com.skyrocket.core.docai.policy.DecisionPolicy;
import com.skyrocket.core.docai.policy.DocumentRule;
import com.skyrocket.core.docai.policy.Severity;
import com.skyrocket.core.document.Documents;
import com.skyrocket.core.party.Consent;
import com.skyrocket.core.party.ConsentPurpose;
import com.skyrocket.core.party.Party;
import com.skyrocket.core.party.PartyService;
import com.skyrocket.core.quote.Quote;
import com.skyrocket.core.quote.QuoteService;
import com.skyrocket.core.task.OpenTask;
import com.skyrocket.core.task.TaskKind;
import com.skyrocket.core.task.Tasks;
import com.skyrocket.kernel.error.LocalizedMessage;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Traitement d'une pièce en attente, dans son locataire (§7.3 à §7.6). Une transaction prépare le dossier : qualité de
 * l'image (un échec bloquant décide sans appel au modèle), consentement du client au traitement automatisé (sans lui,
 * la pièce est à vérifier sans appel au modèle). La lecture par le modèle se fait hors transaction (une lecture qu'il
 * refuse met la pièce à vérifier, jamais refusée) ; une seconde
 * transaction relit la pièce verrouillée et ne décide que si elle est toujours en attente. Une pièce à vérifier ouvre
 * une tâche {@code DOCUMENT_REVIEW} ; journal {@code document.validated}, {@code document.rejected} ou
 * {@code document.review_required}.
 */
@Component
class PieceProcessor {

    /** Acteur technique de l'IA documentaire : lit le devis et le client du dossier comme un agent souscripteur. */
    static final Actor ACTOR = new Actor("docai", "docai", Set.of("UNDERWRITER"));
    static final String REVIEW_QUEUE = "UNDERWRITER";

    private final PieceRepository repository;
    private final QuoteService quotes;
    private final PartyService parties;
    private final Documents documents;
    private final DecisionPolicies policies;
    private final DocumentUnderstandingPort port;
    private final Tasks tasks;
    private final AuditTrail audit;
    private final DocaiProperties properties;
    private final TransactionTemplate transactions;
    private final PieceChecks checks = new PieceChecks(new NameMatcher(NameVariants.defaults()));
    private final DossierContexts contexts;
    private final ApplicationEventPublisher events;

    PieceProcessor(PieceRepository repository, QuoteService quotes, PartyService parties, Documents documents,
            DecisionPolicies policies, DocumentUnderstandingPort port, Tasks tasks, AuditTrail audit,
            DocaiProperties properties, PlatformTransactionManager transactionManager, DossierContexts contexts,
            ApplicationEventPublisher events) {
        this.contexts = contexts;
        this.events = events;
        this.repository = repository;
        this.quotes = quotes;
        this.parties = parties;
        this.documents = documents;
        this.policies = policies;
        this.port = port;
        this.tasks = tasks;
        this.audit = audit;
        this.properties = properties;
        this.transactions = new TransactionTemplate(transactionManager);
    }

    /** Dossier préparé : soit une décision déjà prise, soit une lecture à faire. */
    private record Prepared(Quote quote, DecisionPolicy policy, DocumentRule rule, DossierContext dossier,
            List<CheckResult> quality, UnderstandingRequest request, Decision decision, int imageWidth,
            int imageHeight) {

        Prepared(Quote quote, DecisionPolicy policy, DocumentRule rule, DossierContext dossier,
                List<CheckResult> quality, UnderstandingRequest request, Decision decision) {
            this(quote, policy, rule, dossier, quality, request, decision, 0, 0);
        }
    }

    /** Traite la pièce réservée {@code due} ; l'appelant a placé le contexte de son locataire. */
    void process(PieceRepository.Due due, Instant now) {
        Prepared prepared = transactions.execute(status -> prepare(due.pieceId()));
        if (prepared == null) {
            return;
        }
        if (prepared.decision() != null) {
            finish(due.pieceId(), prepared, prepared.decision(), prepared.quality(), null, 0, now);
            return;
        }
        long started = System.nanoTime();
        Extraction extraction;
        try {
            extraction = port.read(prepared.request());
        } catch (DocumentUnderstandingException failure) {
            failed(due, now);
            return;
        }
        long latency = (System.nanoTime() - started) / 1_000_000;
        extraction = extraction.withinImage(prepared.imageWidth(), prepared.imageHeight());
        List<CheckResult> results = new ArrayList<>(prepared.quality());
        if (extraction.refused()) {
            results.add(new CheckResult(CheckCode.AUTOMATION, CheckResult.Outcome.FAILED, Instructions.automation()));
            finish(due.pieceId(), prepared, new Decision(PieceStatus.TO_REVIEW, Instructions.automation()), results,
                    extraction, latency, now);
            return;
        }
        results.addAll(checks.run(prepared.rule(), extraction, prepared.dossier()));
        finish(due.pieceId(), prepared, DecisionEngine.decide(prepared.rule(), results), results, extraction, latency,
                now);
    }

    /**
     * Lecture en échec : nouvel essai après {@code retry-base × 2^(essais-1)} ; au-delà de {@code max-attempts}, la
     * pièce est à vérifier ({@code AUTOMATION}).
     */
    void failed(PieceRepository.Due due, Instant now) {
        int attempts = due.attempts() + 1;
        if (attempts <= properties.worker().maxAttempts()) {
            transactions.executeWithoutResult(status -> repository.reschedule(due.pieceId(), attempts,
                    now.plus(properties.worker().retryBase().multipliedBy(1L << (attempts - 1)))));
            return;
        }
        Prepared prepared = transactions.execute(status -> prepare(due.pieceId()));
        if (prepared == null) {
            return;
        }
        List<CheckResult> results = new ArrayList<>(prepared.quality());
        results.add(new CheckResult(CheckCode.AUTOMATION, CheckResult.Outcome.FAILED, Instructions.automation()));
        finish(due.pieceId(), prepared, new Decision(PieceStatus.TO_REVIEW, Instructions.automation()), results, null, 0,
                now);
    }

    private Prepared prepare(UUID pieceId) {
        Piece piece = repository.find(pieceId).orElse(null);
        if (piece == null || piece.status() != PieceStatus.PENDING) {
            repository.dequeue(pieceId);
            return null;
        }
        Quote quote = quotes.revisions(ACTOR, piece.quoteId()).getFirst();
        DecisionPolicy policy = policies.forProduct(quote.productCode()).orElse(null);
        DocumentRule rule = policy == null ? null : policy.rule(piece.type()).orElse(null);
        if (rule == null) {
            List<CheckResult> automation = List.of(
                    new CheckResult(CheckCode.AUTOMATION, CheckResult.Outcome.FAILED, Instructions.automation()));
            return new Prepared(quote, policy, null, null, automation, null,
                    new Decision(PieceStatus.TO_REVIEW, Instructions.automation()));
        }
        Party party = parties.find(ACTOR, quote.partyId());
        DossierContext dossier = contexts.of(ACTOR, quote, policy);
        byte[] original = documents.content(piece.documentId()).orElse(new byte[0]);
        QualityReport report = ImageQuality.assess(original, piece.mediaType());
        if (!report.decodable()) {
            List<CheckResult> unreadable = List.of(new CheckResult(CheckCode.READABLE, CheckResult.Outcome.FAILED,
                    Instructions.readable()));
            return new Prepared(quote, policy, rule, dossier, unreadable, null, DecisionEngine.decide(rule, unreadable));
        }
        List<CheckResult> quality = checks.quality(rule, report.width(), report.height(), report.sharpness());
        boolean blocked = quality.stream().anyMatch(result -> result.outcome() == CheckResult.Outcome.FAILED
                && rule.checks().getOrDefault(result.code(), Severity.BLOCKING) == Severity.BLOCKING);
        if (blocked) {
            return new Prepared(quote, policy, rule, dossier, quality, null, DecisionEngine.decide(rule, quality));
        }
        Consent consent = party.currentConsents().get(ConsentPurpose.AUTOMATED_DOCUMENT_PROCESSING);
        if (consent == null || !consent.granted()) {
            List<CheckResult> results = new ArrayList<>(quality);
            results.add(new CheckResult(CheckCode.CONSENT, CheckResult.Outcome.FAILED, Instructions.consent()));
            return new Prepared(quote, policy, rule, dossier, results, null,
                    new Decision(PieceStatus.TO_REVIEW, Instructions.consent()));
        }
        UnderstandingRequest request = new UnderstandingRequest(piece.type(), report.normalizedJpeg(), "image/jpeg",
                original, piece.mediaType());
        int[] size = ImageQuality.normalizedSize(report.width(), report.height());
        return new Prepared(quote, policy, rule, dossier, quality, request, null, size[0], size[1]);
    }

    private void finish(UUID pieceId, Prepared prepared, Decision decision, List<CheckResult> results,
            Extraction extraction, long latency, Instant now) {
        transactions.executeWithoutResult(status -> {
            Piece piece = repository.findForUpdate(pieceId).orElse(null);
            repository.dequeue(pieceId);
            if (piece == null || piece.status() != PieceStatus.PENDING) {
                return;
            }
            PieceDecision recorded = new PieceDecision(results, decision.instruction(),
                    extraction == null ? Map.of() : extraction.fields(),
                    extraction == null ? null : extraction.model(),
                    extraction == null ? null : extraction.promptVersion(),
                    extraction == null ? null : extraction.schemaVersion(), latency,
                    extraction == null ? 0 : extraction.inputTokens(),
                    extraction == null ? 0 : extraction.outputTokens(), null,
                    extraction == null ? null : extraction.detectedType(),
                    extraction == null ? List.of() : extraction.mrz(), List.of());
            String policyCode = prepared.policy() == null ? piece.policyCode() : prepared.policy().code();
            String policyVersion = prepared.policy() == null ? piece.policyVersion() : prepared.policy().version();
            if (!repository.decide(piece.id(), piece.version(), PieceStatus.PENDING, decision.status(), recorded, now,
                    ACTOR.username(), policyCode, policyVersion)) {
                return;
            }
            Quote quote = prepared.quote();
            boolean sampled = decision.status() == PieceStatus.VALIDATED && prepared.policy() != null
                    && AuditSampler.sampled(piece.id(), prepared.policy().auditRate());
            if (sampled) {
                repository.markSampled(piece.id());
                tasks.open(new OpenTask(TaskKind.DOCUMENT_AUDIT,
                        LocalizedMessage.of(
                                "Validation à auditer : " + piece.type().label().fr() + " du devis " + quote.reference(),
                                "Validation to audit: " + piece.type().label().en() + " of quote " + quote.reference()),
                        DocumentPieces.PIECE_SUBJECT, piece.id(),
                        quote.reference() + " · " + piece.type().label().fr(), DocumentReviews.link(quote.id(),
                                piece.id()),
                        REVIEW_QUEUE, Set.of(), Set.of()), ACTOR);
            }
            if (decision.status() == PieceStatus.TO_REVIEW) {
                tasks.open(new OpenTask(TaskKind.DOCUMENT_REVIEW,
                        LocalizedMessage.of(
                                "Pièce à vérifier : " + piece.type().label().fr() + " du devis " + quote.reference(),
                                "Document to check: " + piece.type().label().en() + " of quote " + quote.reference()),
                        DocumentPieces.PIECE_SUBJECT, piece.id(),
                        quote.reference() + " · " + piece.type().label().fr(), DocumentReviews.link(quote.id(),
                                piece.id()),
                        REVIEW_QUEUE, null, Set.of(), Set.of(),
                        prepared.policy() == null ? null : prepared.policy().reviewDelay()), ACTOR);
            }
            Map<String, Object> details = new LinkedHashMap<>();
            details.put("type", piece.type().name());
            details.put("pieceId", piece.id().toString());
            details.put("policy", policyCode + " " + policyVersion);
            if (sampled) {
                details.put("auditSampled", true);
            }
            if (extraction != null) {
                details.put("model", extraction.model());
            }
            audit.record(new AuditRecord(action(decision.status()), DocumentPieces.SUBJECT, quote.id(),
                    quote.reference(), ACTOR, details));
            if (decision.status() == PieceStatus.REJECTED) {
                events.publishEvent(DocumentPieces.rejected(quote, piece, decision.instruction()));
            }
        });
    }

    static String action(PieceStatus status) {
        return switch (status) {
            case VALIDATED -> "document.validated";
            case REJECTED -> "document.rejected";
            default -> "document.review_required";
        };
    }
}
