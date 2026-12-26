package com.skyrocket.core.policy;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.skyrocket.core.billing.Invoice;
import com.skyrocket.core.common.web.Link;
import com.skyrocket.core.document.StoredDocument;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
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

    /** Quittance : numéro, échéance, montants, état et lettrage. */
    record InvoiceView(
            UUID id,
            String number,
            int instalment,
            int instalments,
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
            Map<String, Link> _links) {

        static PolicyView of(Policy policy, PolicyStatus status, String productName, List<Invoice> invoices,
                List<StoredDocument> documents) {
            String currency = policy.currency();
            var invoice = policy.price().invoice();
            BigDecimal taxes = invoice.taxes().stream()
                    .map(tax -> tax.amount())
                    .reduce(BigDecimal.ZERO, BigDecimal::add);
            Map<String, Link> links = new LinkedHashMap<>();
            links.put("self", new Link(policy(policy.id())));
            links.put("quote", new Link("/api/v1/quotes/" + policy.quoteId()));
            links.put("party", new Link("/api/v1/parties/" + policy.partyId()));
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
                    policy.version(), links);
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
