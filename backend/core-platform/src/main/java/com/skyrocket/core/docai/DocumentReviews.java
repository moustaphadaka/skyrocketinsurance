package com.skyrocket.core.docai;

import com.skyrocket.core.common.security.Actor;
import com.skyrocket.core.docai.policy.DecisionPolicies;
import com.skyrocket.core.docai.policy.DecisionPolicy;
import com.skyrocket.core.party.Party;
import com.skyrocket.core.party.PartyService;
import com.skyrocket.core.quote.Quote;
import com.skyrocket.core.quote.QuoteService;
import com.skyrocket.kernel.error.LocalizedMessage;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * File de la console de revue (§7.7) : pièces à vérifier (genre {@code REVIEW}), échéance à la décision de l'IA plus
 * le délai de revue de la politique du produit (décision n°20), les plus urgentes d'abord. Réservée aux agents
 * habilités ({@link DocumentPieces#DECIDERS}).
 */
@Service
public class DocumentReviews {

    /** Genre de file : pièces à vérifier ou validations automatiques à auditer. */
    public enum Kind { REVIEW, AUDIT }

    /** Pièces lues au plus pour former la file. */
    static final int SCAN_LIMIT = 1000;

    /** Élément de la file. */
    public record Review(Piece piece, Quote quote, String partyName, LocalizedMessage instruction, Instant queuedAt,
            Instant dueAt, boolean overdue) {}

    private final PieceRepository repository;
    private final DecisionPolicies policies;
    private final QuoteService quotes;
    private final PartyService parties;
    private final Clock clock = Clock.systemUTC();

    DocumentReviews(PieceRepository repository, DecisionPolicies policies, QuoteService quotes, PartyService parties) {
        this.repository = repository;
        this.policies = policies;
        this.quotes = quotes;
        this.parties = parties;
    }

    /** Délai d'un audit, celui de la tâche DOCUMENT_AUDIT (une semaine). */
    static final Duration AUDIT_DELAY = Duration.ofDays(7);

    /** Écran de revue d'une pièce dans la console. */
    public static String link(UUID quoteId, UUID pieceId) {
        return "/revue-pieces/devis/" + quoteId + "/pieces/" + pieceId;
    }

    /** File du genre demandé, triée par échéance croissante (403 hors rôles habilités). */
    @Transactional(readOnly = true)
    public List<Review> list(Actor actor, Kind kind) {
        actor.requireAnyRole(DocumentPieces.DECIDERS);
        Instant now = clock.instant();
        Map<UUID, Quote> quotesById = new HashMap<>();
        Map<UUID, String> names = new HashMap<>();
        List<Review> reviews = new ArrayList<>();
        List<Piece> pieces = kind == Kind.AUDIT ? repository.sampled(SCAN_LIMIT)
                : repository.inStatus(PieceStatus.TO_REVIEW, SCAN_LIMIT);
        for (Piece piece : pieces) {
            Quote quote = quotesById.computeIfAbsent(piece.quoteId(),
                    id -> quotes.revisions(actor, id).getFirst());
            String name = names.computeIfAbsent(quote.partyId(), id -> parties.find(actor, id).displayName());
            Duration delay = kind == Kind.AUDIT ? AUDIT_DELAY
                    : policies.byCode(piece.policyCode(), piece.policyVersion())
                            .map(DecisionPolicy::reviewDelay).orElse(DecisionPolicy.DEFAULT_REVIEW_DELAY);
            Instant dueAt = piece.decidedAt().plus(delay);
            reviews.add(new Review(piece, quote, name,
                    piece.decision() == null ? null : piece.decision().instruction(), piece.decidedAt(), dueAt,
                    dueAt.isBefore(now)));
        }
        reviews.sort(Comparator.comparing(Review::dueAt).thenComparing(review -> review.piece().id()));
        return reviews;
    }
}
