package com.skyrocket.core.quote;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.skyrocket.core.audit.AuditEntry;
import com.skyrocket.core.common.web.Link;
import com.skyrocket.core.evidence.EvidenceDocument;
import com.skyrocket.core.evidence.EvidenceFile;
import com.skyrocket.core.evidence.EvidenceStep;
import com.skyrocket.core.messaging.MessageChannel;
import com.skyrocket.core.party.PartyMatch;
import com.skyrocket.core.product.SalePrice;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import tools.jackson.databind.JsonNode;

/** Vues JSON des devis (contrat {@code quote.yaml}) : montants en chaînes décimales avec leur devise. */
final class QuoteViews {

    static final String QUOTES = "/api/v1/quotes";

    private QuoteViews() {}

    static String quote(UUID id) {
        return QUOTES + "/" + id;
    }

    /** Lien de chaque action permise, nommée comme dans {@link QuoteService#allowedActions(com.skyrocket.core.common.security.Actor, Quote)}. */
    private static final Map<String, String> ACTIONS = Map.ofEntries(
            Map.entry("update", ""),
            Map.entry("price", "/pricing"),
            Map.entry("compare", "/plan-comparisons"),
            Map.entry("issue", "/issue"),
            Map.entry("revise", "/revisions"),
            Map.entry("cancel", "/cancellation"),
            Map.entry("approveReferral", "/referral-approval"),
            Map.entry("approveReferralOnBehalf", "/referral-approval"),
            Map.entry("rejectReferral", "/referral-rejection"),
            Map.entry("rejectReferralOnBehalf", "/referral-rejection"),
            Map.entry("requestAcceptance", "/acceptance-request"),
            Map.entry("accept", "/acceptance"),
            Map.entry("acceptOnBehalf", "/acceptance"),
            Map.entry("transfer", "/transfer"),
            Map.entry("requestComplement", "/complement-request"),
            Map.entry("sendComplement", "/complement"),
            Map.entry("claimTransfer", "/transfer-claim"),
            Map.entry("claimTransferOnBehalf", "/transfer-claim"),
            Map.entry("finalCheck", "/final-check"),
            Map.entry("bind", "/bind"),
            Map.entry("rejectTransfer", "/transfer-rejection"),
            Map.entry("rejectTransferOnBehalf", "/transfer-rejection"));

    /**
     * Acceptation vue de l'appelant : code en attente (s'il y en a un), canaux joignables (devis émis seulement) et
     * existence du dossier de preuve.
     */
    record AcceptanceState(
            Optional<QuoteService.PendingAcceptance> pending, List<MessageChannel> channels, boolean evidence) {}

    /** Client du devis : identifiant, nom affiché, KYC du jour. */
    record PartyRef(UUID id, String displayName, @JsonInclude(JsonInclude.Include.NON_NULL) String kycLevel) {

        static PartyRef of(UUID id, PartyMatch summary) {
            return summary == null
                    ? new PartyRef(id, id.toString(), null)
                    : new PartyRef(id, summary.displayName(), summary.kycLevel().name());
        }
    }

    /** Produit du devis : code, nom dans la langue de la réponse, numéro de version. */
    record ProductRef(String code, String name, String version) {}

    record Amount(String amount, String currency) {

        static Amount of(BigDecimal amount, String currency) {
            return amount == null ? null : new Amount(amount.toPlainString(), currency);
        }
    }

    /** Contrat émis depuis le devis : identifiant, numéro, émission et auteur. */
    record PolicyRef(UUID id, String number, Instant boundAt, String boundBy) {

        static PolicyRef of(Quote.Binding binding) {
            return binding == null
                    ? null
                    : new PolicyRef(binding.policyId(), binding.policyNumber(), binding.boundAt(), binding.boundBy());
        }
    }

    /** Devis complet. */
    record QuoteView(
            UUID id,
            String number,
            int revision,
            String reference,
            String status,
            PartyRef party,
            ProductRef product,
            String plan,
            List<String> options,
            Map<String, JsonNode> inputs,
            Map<String, JsonNode> answers,
            LocalDate effectiveDate,
            @JsonInclude(JsonInclude.Include.NON_NULL) PriceView price,
            @JsonInclude(JsonInclude.Include.NON_NULL) Amount total,
            @JsonInclude(JsonInclude.Include.NON_NULL) LocalDate validUntil,
            @JsonInclude(JsonInclude.Include.NON_NULL) Instant issuedAt,
            @JsonInclude(JsonInclude.Include.NON_NULL) String issuedBy,
            Instant createdAt,
            String createdBy,
            @JsonInclude(JsonInclude.Include.NON_NULL) Instant updatedAt,
            @JsonInclude(JsonInclude.Include.NON_NULL) String updatedBy,
            List<RuleView> rules,
            @JsonInclude(JsonInclude.Include.NON_NULL) ReferralView referral,
            @JsonInclude(JsonInclude.Include.NON_NULL) DeclarationView declaration,
            @JsonInclude(JsonInclude.Include.NON_NULL) AcceptanceView acceptance,
            @JsonInclude(JsonInclude.Include.NON_NULL) PendingAcceptanceView pendingAcceptance,
            @JsonInclude(JsonInclude.Include.NON_NULL) List<String> acceptanceChannels,
            @JsonInclude(JsonInclude.Include.NON_NULL) TransferView transfer,
            @JsonInclude(JsonInclude.Include.NON_NULL) PolicyRef policy,
            @JsonInclude(JsonInclude.Include.NON_NULL) Instant capturedOfflineAt,
            Map<String, Link> _links) {

        static QuoteView of(
                Quote quote,
                QuoteStatus status,
                PartyRef party,
                ProductRef product,
                Set<String> actions,
                AcceptanceState acceptance,
                String language) {
            String currency = quote.price() == null ? null : quote.price().currency();
            String self = quote(quote.id());
            Map<String, Link> links = new LinkedHashMap<>();
            links.put("self", new Link(self));
            links.put("party", new Link("/api/v1/parties/" + quote.partyId()));
            links.put("history", new Link(self + "/history"));
            links.put("revisions", new Link(self + "/revisions"));
            if (quote.supersededBy() != null) {
                links.put("supersededBy", new Link(quote(quote.supersededBy())));
            }
            ACTIONS.keySet().stream()
                    .sorted()
                    .filter(actions::contains)
                    .forEach(action -> links.put(action, new Link(self + ACTIONS.get(action))));
            if (acceptance.evidence()) {
                links.put("evidence", new Link(self + "/evidence"));
            }
            if (quote.binding() != null) {
                links.put("policy", new Link("/api/v1/policies/" + quote.binding().policyId()));
            }
            return new QuoteView(
                    quote.id(),
                    quote.number(),
                    quote.revision(),
                    quote.reference(),
                    status.name(),
                    party,
                    product,
                    quote.plan(),
                    quote.options(),
                    quote.inputs(),
                    quote.answers(),
                    quote.effectiveDate(),
                    quote.price() == null ? null : PriceView.of(quote.price()),
                    Amount.of(quote.total(), currency),
                    quote.validUntil(),
                    quote.issuedAt(),
                    quote.issuedBy(),
                    quote.createdAt(),
                    quote.createdBy(),
                    quote.updatedAt(),
                    quote.updatedBy(),
                    quote.rules().stream().map(rule -> RuleView.of(rule, language)).toList(),
                    ReferralView.of(quote.referral()),
                    DeclarationView.of(quote.declaration(), language),
                    AcceptanceView.of(quote.acceptance()),
                    acceptance.pending().map(PendingAcceptanceView::of).orElse(null),
                    acceptance.channels() == null ? null : acceptance.channels().stream().map(Enum::name).toList(),
                    TransferView.of(quote.transfer()),
                    PolicyRef.of(quote.binding()),
                    quote.capturedOfflineAt(),
                    links);
        }
    }

    /**
     * Transmission à l'agent : auteur, date et mot du courtier, échanges, complément attendu, prise en charge ou refus.
     */
    record TransferView(
            Instant transferredAt,
            String transferredBy,
            @JsonInclude(JsonInclude.Include.NON_NULL) String comment,
            List<Quote.Transfer.Exchange> exchanges,
            boolean complementRequested,
            @JsonInclude(JsonInclude.Include.NON_NULL) Instant claimedAt,
            @JsonInclude(JsonInclude.Include.NON_NULL) String claimedBy,
            @JsonInclude(JsonInclude.Include.NON_NULL) Instant rejectedAt,
            @JsonInclude(JsonInclude.Include.NON_NULL) String rejectedBy,
            @JsonInclude(JsonInclude.Include.NON_NULL) String reason) {

        static TransferView of(Quote.Transfer transfer) {
            return transfer == null
                    ? null
                    : new TransferView(transfer.transferredAt(), transfer.transferredBy(), transfer.comment(),
                            transfer.exchanges(), transfer.complementRequested(), transfer.claimedAt(),
                            transfer.claimedBy(), transfer.rejectedAt(), transfer.rejectedBy(), transfer.reason());
        }
    }

    /** Code d'acceptation en attente : canal, numéro, envoi, expiration, nouveau code possible, essais restants. */
    /**
     * Acceptation du client : {@code CODE} (code saisi, canal et numéro) ou {@code ADMIN_ON_BEHALF} (administrateur au
     * nom du client, avec son motif).
     */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    record AcceptanceView(String method, String channel, String recipient, Instant codeSentAt, Instant acceptedAt,
            String acceptedBy, String onBehalfReason) {

        static AcceptanceView of(Quote.Acceptance acceptance) {
            return acceptance == null ? null : new AcceptanceView(
                    acceptance.onBehalf() ? "ADMIN_ON_BEHALF" : "CODE", acceptance.channel(), acceptance.recipient(),
                    acceptance.codeSentAt(), acceptance.acceptedAt(), acceptance.acceptedBy(),
                    acceptance.onBehalfReason());
        }
    }

    record PendingAcceptanceView(
            String channel, String recipient, Instant sentAt, Instant expiresAt, Instant resendAfter, int attemptsLeft) {

        static PendingAcceptanceView of(QuoteService.PendingAcceptance pending) {
            return new PendingAcceptanceView(pending.channel().name(), pending.recipient(), pending.sentAt(),
                    pending.expiresAt(), pending.resendAfter(), pending.attemptsLeft());
        }
    }

    /** Dossier de preuve : étapes chaînées et cachetées, intégrité recalculée, clé publique du cachet. */
    record EvidenceView(String subjectType, UUID subjectId, List<EvidenceStepView> steps, IntegrityView integrity,
            EvidenceFile.SealKey seal) {

        static EvidenceView of(EvidenceFile file) {
            return new EvidenceView(file.subjectType(), file.subjectId(),
                    file.steps().stream().map(EvidenceStepView::of).toList(),
                    new IntegrityView(file.integrity().verified(), file.integrity().brokenAt(),
                            file.integrity().reason()),
                    file.seal());
        }
    }

    record EvidenceStepView(
            int sequence,
            Instant occurredAt,
            String step,
            String actorName,
            @JsonInclude(JsonInclude.Include.NON_NULL) String ip,
            @JsonInclude(JsonInclude.Include.NON_NULL) String userAgent,
            List<EvidenceDocument> documents,
            Map<String, Object> details,
            String hash,
            String seal) {

        static EvidenceStepView of(EvidenceStep step) {
            return new EvidenceStepView(step.sequence(), step.occurredAt(), step.step(), step.actorName(), step.ip(),
                    step.userAgent(), step.documents(), step.details(), step.hash(), step.seal());
        }
    }

    record IntegrityView(
            boolean verified,
            @JsonInclude(JsonInclude.Include.NON_NULL) Integer brokenAt,
            @JsonInclude(JsonInclude.Include.NON_NULL) String reason) {}

    /** Déclaration archivée à l'émission, libellés dans la langue de la réponse. */
    record DeclarationView(Instant declaredAt, List<DeclaredAnswerView> answers) {

        static DeclarationView of(Quote.Declaration declaration, String language) {
            return declaration == null
                    ? null
                    : new DeclarationView(declaration.declaredAt(), declaration.answers().stream()
                            .map(answer -> new DeclaredAnswerView(
                                    answer.code(),
                                    answer.purpose(),
                                    answer.label().in(language),
                                    answer.answer(),
                                    answer.answerLabel() == null ? null : answer.answerLabel().in(language),
                                    answer.contractual()))
                            .toList());
        }
    }

    record DeclaredAnswerView(
            String code,
            String purpose,
            String label,
            JsonNode answer,
            @JsonInclude(JsonInclude.Include.NON_NULL) String answerLabel,
            boolean contractual) {}

    /** Règle de souscription déclenchée à la tarification : message dans la langue de la réponse. */
    record RuleView(
            String code, String effect, String message, @JsonInclude(JsonInclude.Include.NON_NULL) Integer level) {

        static RuleView of(SalePrice.SaleRule rule, String language) {
            return new RuleView(rule.code(), rule.effect(), rule.message().in(language), rule.level());
        }
    }

    /** Renvoi : niveau demandé et, une fois arbitré, l'arbitre, le moment et son commentaire. */
    record ReferralView(
            int level,
            @JsonInclude(JsonInclude.Include.NON_NULL) String decidedBy,
            @JsonInclude(JsonInclude.Include.NON_NULL) Instant decidedAt,
            @JsonInclude(JsonInclude.Include.NON_NULL) String comment) {

        static ReferralView of(Quote.Referral referral) {
            return referral == null
                    ? null
                    : new ReferralView(referral.level(), referral.decidedBy(), referral.decidedAt(), referral.comment());
        }
    }

    /** Ligne de la liste des devis. */
    record QuoteSummaryView(
            UUID id,
            String number,
            int revision,
            String reference,
            String status,
            PartyRef party,
            ProductRef product,
            String plan,
            @JsonInclude(JsonInclude.Include.NON_NULL) Amount total,
            @JsonInclude(JsonInclude.Include.NON_NULL) LocalDate validUntil,
            Instant createdAt,
            String createdBy,
            @JsonInclude(JsonInclude.Include.NON_NULL) Boolean complementRequested,
            Map<String, Link> _links) {

        static QuoteSummaryView of(Quote quote, QuoteStatus status, PartyRef party, ProductRef product) {
            boolean pending = status == QuoteStatus.TRANSFERRED && quote.transfer() != null
                    && quote.transfer().complementRequested();
            return new QuoteSummaryView(quote.id(), quote.number(), quote.revision(), quote.reference(), status.name(),
                    party, product, quote.plan(),
                    Amount.of(quote.total(), quote.price() == null ? null : quote.price().currency()),
                    quote.validUntil(), quote.createdAt(), quote.createdBy(), pending ? Boolean.TRUE : null,
                    Map.of("self", new Link(quote(quote.id()))));
        }
    }

    /** Prix figé : même forme que la simulation de l'atelier, sans la trace. */
    record PriceView(
            String currency,
            String plan,
            List<CoverageView> coverages,
            Amount total,
            PackView pack,
            InvoiceView invoice,
            int termMonths,
            List<InstalmentView> schedule) {

        static PriceView of(SalePrice price) {
            String currency = price.currency();
            return new PriceView(
                    currency,
                    price.plan(),
                    price.coverages().stream()
                            .map(coverage -> new CoverageView(coverage.code(), Amount.of(coverage.premium(), currency)))
                            .toList(),
                    Amount.of(price.netPremium(), currency),
                    new PackView(price.pack().jurisdiction(), price.pack().version(),
                            price.pack().effectiveFrom().toString()),
                    new InvoiceView(
                            Amount.of(price.invoice().netPremium(), currency),
                            Amount.of(price.invoice().policyFee(), currency),
                            price.invoice().taxes().stream()
                                    .map(tax -> new TaxView(tax.code(), tax.label(),
                                            tax.rate().stripTrailingZeros().toPlainString(),
                                            Amount.of(tax.base(), currency), Amount.of(tax.amount(), currency)))
                                    .toList(),
                            Amount.of(price.invoice().rounding(), currency),
                            Amount.of(price.invoice().total(), currency)),
                    price.termMonths(),
                    price.schedule().stream()
                            .map(instalment -> new InstalmentView(
                                    instalment.number(),
                                    instalment.dueDate(),
                                    Amount.of(instalment.netPremium(), currency),
                                    Amount.of(instalment.policyFee(), currency),
                                    Amount.of(instalment.taxes(), currency),
                                    Amount.of(instalment.rounding(), currency),
                                    Amount.of(instalment.amount(), currency)))
                            .toList());
        }
    }

    record CoverageView(String coverage, Amount premium) {}

    record PackView(String jurisdiction, String version, String effectiveFrom) {}

    record InvoiceView(Amount netPremium, Amount policyFee, List<TaxView> taxes, Amount rounding, Amount total) {}

    record TaxView(String code, Map<String, String> label, String rate, Amount base, Amount amount) {}

    record InstalmentView(
            int number,
            LocalDate dueDate,
            Amount netPremium,
            Amount policyFee,
            Amount taxes,
            Amount rounding,
            Amount amount) {}

    /** Formule comparée : prix, ou raison du refus. */
    record ComparisonView(
            String plan,
            String name,
            @JsonInclude(JsonInclude.Include.NON_NULL) PriceView price,
            @JsonInclude(JsonInclude.Include.NON_NULL) String error) {

        static ComparisonView of(PlanComparison comparison, String language) {
            return new ComparisonView(
                    comparison.plan(),
                    comparison.name().in(language),
                    comparison.price() == null ? null : PriceView.of(comparison.price()),
                    comparison.error() == null ? null : comparison.error().in(language));
        }
    }

    /** Entrée de l'historique : action en nom d'API (QUOTE_CREATED…), auteur, détails. */
    record HistoryEntry(long sequence, Instant occurredAt, String action, String actorName, Map<String, Object> details) {

        static HistoryEntry of(AuditEntry entry) {
            return new HistoryEntry(entry.sequence(), entry.occurredAt(),
                    entry.action().replace('.', '_').toUpperCase(Locale.ROOT), entry.actorName(), entry.details());
        }
    }

    record Items<T>(List<T> items, Map<String, Link> _links) {

        static <T> Items<T> of(List<T> items, String self) {
            return new Items<>(items, Map.of("self", new Link(self)));
        }
    }
}
