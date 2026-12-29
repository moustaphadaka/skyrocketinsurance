package com.skyrocket.core.policy;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.skyrocket.core.billing.Invoice;
import com.skyrocket.core.common.web.HalFormsTemplate;
import com.skyrocket.core.common.web.Languages;
import com.skyrocket.core.common.web.Link;
import com.skyrocket.core.document.StoredDocument;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import tools.jackson.databind.JsonNode;

/** Représentations HAL des contrats (contrat {@code policy.yaml}). */
final class PolicyViews {

    static final String POLICIES = "/api/v1/policies";

    private PolicyViews() {}

    static String policy(UUID id) {
        return POLICIES + "/" + id;
    }

    static String document(UUID policyId, UUID documentId) {
        return policy(policyId) + "/documents/" + documentId;
    }

    /** Montant en texte décimal sans zéros superflus (« 157000 », « 0.5 ») et sa devise. */
    record Amount(String amount, String currency) {

        static Amount of(BigDecimal amount, String currency) {
            return amount == null ? null : new Amount(amount.stripTrailingZeros().toPlainString(), currency);
        }
    }

    record QuoteRef(UUID id, String reference) {}

    record PartyRef(UUID id, String displayName) {}

    record ProductRef(String code, String name, String version) {}

    /** Prime figée du contrat : prime nette, accessoires, taxes, arrondi et total. */
    record PremiumView(Amount netPremium, Amount policyFee, Amount taxes, Amount rounding, Amount total) {}

    /** Quittance : numéro, échéance (absente pour un remboursement), montants, état et lettrage. */
    record InvoiceView(
            UUID id,
            String number,
            @JsonInclude(JsonInclude.Include.NON_NULL) Integer instalment,
            @JsonInclude(JsonInclude.Include.NON_NULL) Integer instalments,
            LocalDate dueDate,
            String status,
            Amount netPremium,
            Amount policyFee,
            Amount taxes,
            Amount rounding,
            Amount total,
            String paymentReference,
            String paymentMethod,
            @JsonInclude(JsonInclude.Include.NON_NULL) String transactionId,
            @JsonInclude(JsonInclude.Include.NON_NULL) Instant paidAt,
            Instant issuedAt) {

        static InvoiceView of(Invoice invoice) {
            String currency = invoice.currency();
            return new InvoiceView(invoice.id(), invoice.number(), invoice.instalment(), invoice.instalments(),
                    invoice.dueDate(), invoice.status().name(), Amount.of(invoice.netPremium(), currency),
                    Amount.of(invoice.policyFee(), currency), Amount.of(invoice.taxes(), currency),
                    Amount.of(invoice.rounding(), currency), Amount.of(invoice.total(), currency),
                    invoice.paymentReference(), invoice.paymentMethod(), invoice.transactionId(), invoice.paidAt(),
                    invoice.issuedAt());
        }
    }

    /** Document du contrat, sans ses octets, avec son lien de téléchargement. */
    record DocumentView(
            UUID id, String kind, String fileName, String mediaType, int size, String sha256, Instant createdAt,
            Map<String, Link> _links) {

        static DocumentView of(UUID policyId, StoredDocument document) {
            return new DocumentView(document.id(), document.kind(), document.fileName(), document.mediaType(),
                    document.size(), document.sha256(), document.createdAt(),
                    Map.of("download", new Link(document(policyId, document.id()))));
        }
    }

    /** Contrat complet : prime, quittances et documents. */
    record PolicyView(
            UUID id,
            String number,
            String status,
            QuoteRef quote,
            PartyRef party,
            ProductRef product,
            String plan,
            List<String> options,
            Map<String, JsonNode> inputs,
            Instant startsAt,
            LocalDate endsOn,
            int termMonths,
            Amount total,
            PremiumView premium,
            Instant issuedAt,
            String issuedBy,
            List<InvoiceView> invoices,
            List<DocumentView> documents,
            long version,
            Map<String, Link> _links,
            @JsonInclude(JsonInclude.Include.NON_EMPTY) Map<String, HalFormsTemplate> _templates) {

        static PolicyView of(Policy policy, PolicyStatus status, String productName, List<Invoice> invoices,
                List<StoredDocument> documents, Set<String> actions, String language) {
            String currency = policy.currency();
            var invoice = policy.price().invoice();
            BigDecimal taxes = invoice.taxes().stream()
                    .map(tax -> tax.amount())
                    .reduce(BigDecimal.ZERO, BigDecimal::add);
            Map<String, Link> links = new LinkedHashMap<>();
            links.put("self", new Link(policy(policy.id())));
            links.put("quote", new Link("/api/v1/quotes/" + policy.quoteId()));
            links.put("party", new Link("/api/v1/parties/" + policy.partyId()));
            links.put("transactions", new Link(policy(policy.id()) + "/transactions"));
            links.put("coverage", new Link(policy(policy.id()) + "/coverage"));
            return new PolicyView(policy.id(), policy.number(), status.name(),
                    new QuoteRef(policy.quoteId(), policy.quoteReference()),
                    new PartyRef(policy.partyId(), policy.partyName()),
                    new ProductRef(policy.productCode(), productName, policy.versionNumber()),
                    policy.plan(), policy.options(), policy.inputs(), policy.startsAt(), policy.endsOn(),
                    policy.price().termMonths(), Amount.of(policy.total(), currency),
                    new PremiumView(Amount.of(invoice.netPremium(), currency), Amount.of(invoice.policyFee(), currency),
                            Amount.of(taxes, currency), Amount.of(invoice.rounding(), currency),
                            Amount.of(invoice.total(), currency)),
                    policy.issuedAt(), policy.issuedBy(), invoices.stream().map(InvoiceView::of).toList(),
                    documents.stream().map(document -> DocumentView.of(policy.id(), document)).toList(),
                    policy.version(), links, templates(policy.id(), actions, language));
        }
    }

    /**
     * Gabarits HAL-FORMS des actions de gestion permises (simulateCancellation, cancel, suspend, reinstate,
     * simulateAnnulment, annul, issueDuplicate), dans cet ordre, titrés dans la langue de la réponse.
     */
    static Map<String, HalFormsTemplate> templates(UUID policyId, Set<String> actions, String language) {
        boolean en = Languages.ENGLISH.equals(language);
        String self = policy(policyId);
        HalFormsTemplate.Property effectiveOn = new HalFormsTemplate.Property("effectiveOn", true, "date", null);
        HalFormsTemplate.Property reason = new HalFormsTemplate.Property("reason", true, "text", null);
        HalFormsTemplate.Property note = new HalFormsTemplate.Property("note", false, "textarea",
                PolicyLifecycle.NOTE_MAX);
        Map<String, HalFormsTemplate> all = new LinkedHashMap<>();
        all.put(PolicyLifecycle.SIMULATE_CANCELLATION, new HalFormsTemplate("POST", self + "/cancellation-simulations",
                en ? "Simulate the cancellation" : "Simuler la résiliation", List.of(effectiveOn, reason)));
        all.put(PolicyLifecycle.CANCEL, new HalFormsTemplate("POST", self + "/cancellations",
                en ? "Cancel the policy" : "Résilier le contrat", List.of(effectiveOn, reason, note)));
        all.put(PolicyLifecycle.SUSPEND, new HalFormsTemplate("POST", self + "/suspensions",
                en ? "Suspend cover" : "Suspendre la garantie", List.of(effectiveOn, reason, note)));
        all.put(PolicyLifecycle.REINSTATE, new HalFormsTemplate("POST", self + "/reinstatements",
                en ? "Reinstate cover" : "Remettre en vigueur", List.of(effectiveOn,
                        new HalFormsTemplate.Property("extendTerm", false, "checkbox", null))));
        all.put(PolicyLifecycle.SIMULATE_ANNULMENT, new HalFormsTemplate("POST", self + "/annulment-simulations",
                en ? "Simulate the annulment" : "Simuler l'annulation", List.of(reason)));
        all.put(PolicyLifecycle.ANNUL, new HalFormsTemplate("POST", self + "/annulments",
                en ? "Annul the policy" : "Annuler le contrat", List.of(reason, note)));
        all.put(PolicyLifecycle.ISSUE_DUPLICATE, new HalFormsTemplate("POST", self + "/duplicates",
                en ? "Issue a duplicate" : "Délivrer un duplicata",
                List.of(new HalFormsTemplate.Property("document", true, "text", null), reason, note)));
        all.keySet().retainAll(actions);
        return all;
    }

    /** Résiliation simulée. */
    record CancellationSimulationView(
            LocalDate effectiveOn,
            String reason,
            Amount refund,
            long unexpiredDays,
            long termDays,
            Instant attestationRevokedFrom,
            String statusAfter) {

        static CancellationSimulationView of(CancellationSimulation simulation) {
            Refund refund = simulation.refund();
            return new CancellationSimulationView(simulation.effectiveOn(), simulation.reason().name(),
                    Amount.of(refund.amount(), refund.currency()), refund.unexpiredDays(), refund.termDays(),
                    simulation.attestationRevokedFrom(), simulation.statusAfter().name());
        }
    }

    /** Annulation simulée. */
    record AnnulmentSimulationView(String reason, Amount refund, Instant attestationRevokedAt, String statusAfter) {

        static AnnulmentSimulationView of(AnnulmentSimulation simulation) {
            return new AnnulmentSimulationView(simulation.reason().name(),
                    Amount.of(simulation.refund(), simulation.currency()), simulation.attestationRevokedAt(),
                    simulation.statusAfter().name());
        }
    }

    /** Transaction du contrat, avec le lien de son avenant ({@code endorsement}) ou de son duplicata ({@code document}). */
    record TransactionView(
            UUID id,
            int sequence,
            String type,
            LocalDate effectiveOn,
            Instant recordedAt,
            String recordedBy,
            @JsonInclude(JsonInclude.Include.NON_NULL) String reason,
            @JsonInclude(JsonInclude.Include.NON_NULL) String note,
            @JsonInclude(JsonInclude.Include.NON_NULL) Amount refund,
            @JsonInclude(JsonInclude.Include.NON_NULL) String duplicateOf,
            LocalDate endsOn,
            Map<String, Link> _links) {

        static TransactionView of(PolicyTransaction transaction) {
            String rel = transaction.type() == PolicyTransactionType.DUPLICATE ? "document" : "endorsement";
            Map<String, Link> links = transaction.documentId() == null
                    ? Map.of()
                    : Map.of(rel, new Link(document(transaction.policyId(), transaction.documentId())));
            return new TransactionView(transaction.id(), transaction.sequence(), transaction.type().name(),
                    transaction.effectiveOn(), transaction.recordedAt(), transaction.recordedBy(), transaction.reason(),
                    transaction.note(), Amount.of(transaction.refund(), transaction.currency()),
                    transaction.duplicateOf() == null ? null : transaction.duplicateOf().name(), transaction.endsOn(),
                    links);
        }
    }

    /** Période de la frise, du premier au dernier jour inclus (sans fin pour une résiliation). */
    record PeriodView(String status, LocalDate from, LocalDate through) {

        static PeriodView of(PolicyTimeline.Segment segment) {
            return new PeriodView(segment.status().name(), segment.from(),
                    segment.toExclusive() == null ? null : segment.toExclusive().minusDays(1));
        }
    }

    /** Couverture au jour, telle que connue à l'instant. */
    record CoverageView(
            LocalDate on, Instant asOf, String status, LocalDate endsOn, List<PeriodView> periods,
            Map<String, Link> _links) {

        static CoverageView of(PolicyCoverage coverage, String self) {
            return new CoverageView(coverage.on(), coverage.asOf(), coverage.status().name(), coverage.endsOn(),
                    coverage.periods().stream().map(PeriodView::of).toList(), Map.of("self", new Link(self)));
        }
    }

    /** Contrat dans une liste. */
    record PolicySummaryView(
            UUID id,
            String number,
            String status,
            QuoteRef quote,
            PartyRef party,
            ProductRef product,
            String plan,
            Instant startsAt,
            LocalDate endsOn,
            Amount total,
            Instant issuedAt,
            String issuedBy,
            Map<String, Link> _links) {

        static PolicySummaryView of(PolicySummary policy, PolicyStatus status, String productName) {
            return new PolicySummaryView(policy.id(), policy.number(), status.name(),
                    new QuoteRef(policy.quoteId(), policy.quoteReference()),
                    new PartyRef(policy.partyId(), policy.partyName()),
                    new ProductRef(policy.productCode(), productName, policy.versionNumber()), policy.plan(),
                    policy.startsAt(), policy.endsOn(), Amount.of(policy.total(), policy.currency()),
                    policy.issuedAt(), policy.issuedBy(), Map.of("self", new Link(policy(policy.id()))));
        }
    }
}
