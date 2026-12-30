package com.skyrocket.core.policy;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.skyrocket.core.billing.Invoice;
import com.skyrocket.core.billing.InvoiceSettlement.Lines;
import com.skyrocket.core.billing.PaymentRequest;
import com.skyrocket.core.billing.PaymentService.Proposal;
import com.skyrocket.core.common.web.HalFormsTemplate;
import com.skyrocket.core.common.web.Languages;
import com.skyrocket.core.common.web.Link;
import com.skyrocket.core.document.StoredDocument;
import com.skyrocket.core.product.Offer;
import com.skyrocket.core.product.SalePrice;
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
    static final String PAYMENTS = "/api/v1/payment-requests";

    private PolicyViews() {}

    static String policy(UUID id) {
        return POLICIES + "/" + id;
    }

    static String document(UUID policyId, UUID documentId) {
        return policy(policyId) + "/documents/" + documentId;
    }

    static String invoice(UUID policyId, UUID invoiceId) {
        return policy(policyId) + "/invoices/" + invoiceId;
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

    /**
     * Quittance : numéro, nature, échéance (absente pour un remboursement), montants, état, retard, lettrage et
     * remboursement ; dans sa lecture seule, ses demandes de paiement, le paiement proposé et ses gabarits.
     */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    record InvoiceView(
            UUID id,
            String number,
            String kind,
            Integer instalment,
            Integer instalments,
            Integer term,
            Integer endorsement,
            LocalDate dueDate,
            String status,
            boolean overdue,
            Amount netPremium,
            Amount policyFee,
            Amount taxes,
            Amount rounding,
            Amount total,
            String paymentReference,
            String paymentMethod,
            String transactionId,
            Instant paidAt,
            Instant cancelledAt,
            String cancelReason,
            String refundOf,
            String refundMethod,
            String refundReference,
            Instant refundedAt,
            String refundedBy,
            Instant issuedAt,
            long version,
            List<InvoicePaymentView> payments,
            InvoiceProposalView proposal,
            List<InvoiceReminderView> reminders,
            InvoiceDunningView dunning,
            Map<String, Link> _links,
            @JsonInclude(JsonInclude.Include.NON_EMPTY) Map<String, HalFormsTemplate> _templates) {

        /** Quittance dans la liste du contrat, avec son suivi, sans ses demandes ni ses gabarits. */
        static InvoiceView of(Invoice invoice, LocalDate today, InvoiceFollowUp followUp) {
            return of(invoice, today, null, null, followUp, Map.of());
        }

        /** Quittance lue seule, avec ses demandes de paiement, le paiement proposé et les gabarits permis. */
        static InvoiceView of(PolicyInvoice detail, LocalDate today, Instant now, String language) {
            Invoice invoice = detail.invoice();
            return of(invoice, today,
                    detail.payments().stream().map(payment -> InvoicePaymentView.of(payment, now)).toList(),
                    detail.proposal() == null ? null : InvoiceProposalView.of(detail.proposal()), detail.followUp(),
                    invoiceTemplates(invoice, detail.actions(), language));
        }

        private static InvoiceView of(Invoice invoice, LocalDate today, List<InvoicePaymentView> payments,
                InvoiceProposalView proposal, InvoiceFollowUp followUp, Map<String, HalFormsTemplate> templates) {
            String currency = invoice.currency();
            UUID policyId = invoice.subjectId();
            InvoiceFollowUp tracked = followUp == null ? InvoiceFollowUp.NONE : followUp;
            Map<String, Link> links = new LinkedHashMap<>();
            links.put("self", new Link(invoice(policyId, invoice.id())));
            links.put("policy", new Link(policy(policyId)));
            if (invoice.documentId() != null) {
                links.put("document", new Link(document(policyId, invoice.documentId())));
            }
            if (tracked.dunning() != null && tracked.dunning().noticeDocumentId() != null) {
                links.put("formalNotice", new Link(document(policyId, tracked.dunning().noticeDocumentId())));
            }
            return new InvoiceView(invoice.id(), invoice.number(), invoice.kind().name(), invoice.instalment(),
                    invoice.instalments(), invoice.term(), invoice.endorsement(), invoice.dueDate(), invoice.status().name(), invoice.overdue(today),
                    Amount.of(invoice.netPremium(), currency), Amount.of(invoice.policyFee(), currency),
                    Amount.of(invoice.taxes(), currency), Amount.of(invoice.rounding(), currency),
                    Amount.of(invoice.total(), currency), invoice.paymentReference(), invoice.paymentMethod(),
                    invoice.transactionId(), invoice.paidAt(), invoice.cancelledAt(), invoice.cancelReason(),
                    invoice.refundOf() == null ? null : invoice.refundOf().name(), invoice.refundMethod(),
                    invoice.refundReference(), invoice.refundedAt(), invoice.refundedBy(), invoice.issuedAt(),
                    invoice.version(), payments, proposal,
                    tracked.reminders().stream().map(InvoiceReminderView::of).toList(),
                    InvoiceDunningView.of(tracked), links, templates);
        }
    }

    /** Relance envoyée pour une échéance : décalage de l'échéancier et jour de l'envoi. */
    record InvoiceReminderView(int offsetDays, LocalDate remindedOn) {

        static InvoiceReminderView of(com.skyrocket.core.billing.InvoiceReminder reminder) {
            return new InvoiceReminderView(reminder.offsetDays(), reminder.remindedOn());
        }
    }

    /**
     * Procédure de non-paiement d'une échéance : étape, dates faites, dates prévues tant qu'elle est ouverte (la
     * suspension après la mise en demeure, la résiliation après la suspension) et issue une fois close.
     */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    record InvoiceDunningView(String stage, LocalDate formalNoticeOn, LocalDate suspensionOn, LocalDate suspendedOn,
            LocalDate cancellationOn, LocalDate cancelledOn, LocalDate closedOn, String outcome) {

        /** Procédure du suivi ; {@code null} sans procédure. */
        static InvoiceDunningView of(InvoiceFollowUp followUp) {
            Dunning dunning = followUp.dunning();
            if (dunning == null) {
                return null;
            }
            return new InvoiceDunningView(followUp.stage().name(), dunning.noticeOn(), followUp.suspensionOn(),
                    dunning.suspendedOn(), followUp.cancellationOn(), dunning.cancelledOn(), dunning.closedOn(),
                    dunning.outcome());
        }
    }

    /**
     * Échéance du portefeuille « Impayés » : quittance, contrat et état du jour, client, date, retard, montant, étape
     * de la procédure et prochaine étape prévue.
     */
    record ReceivableView(
            ReceivableInvoiceRef invoice,
            ReceivablePolicyRef policy,
            PartyRef party,
            LocalDate dueDate,
            int daysOverdue,
            Amount total,
            String stage,
            @JsonInclude(JsonInclude.Include.NON_NULL) String nextStep,
            @JsonInclude(JsonInclude.Include.NON_NULL) LocalDate nextStepOn,
            Map<String, Link> _links) {

        static ReceivableView of(Receivable receivable) {
            Map<String, Link> links = new LinkedHashMap<>();
            links.put("self", new Link(PolicyViews.invoice(receivable.policyId(), receivable.invoiceId())));
            links.put("policy", new Link(PolicyViews.policy(receivable.policyId())));
            return new ReceivableView(
                    new ReceivableInvoiceRef(receivable.invoiceId(), receivable.invoiceNumber(),
                            receivable.instalment(), receivable.instalments()),
                    new ReceivablePolicyRef(receivable.policyId(), receivable.policyNumber(),
                            receivable.policyStatus().name()),
                    new PartyRef(receivable.partyId(), receivable.partyName()), receivable.dueDate(),
                    receivable.daysOverdue(), Amount.of(receivable.total(), receivable.currency()),
                    receivable.stage().name(), receivable.nextStep() == null ? null : receivable.nextStep().name(),
                    receivable.nextStepOn(), links);
        }
    }

    /** Quittance d'une échéance impayée : identifiant, numéro, rang et nombre d'échéances. */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    record ReceivableInvoiceRef(UUID id, String number, Integer instalment, Integer instalments) {}

    /** Contrat d'une échéance impayée : identifiant, numéro et état du jour. */
    record ReceivablePolicyRef(UUID id, String number, String status) {}

    /** Demande de paiement d'une échéance : moyen, état du moment, montant et lien vers la demande. */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    record InvoicePaymentView(
            UUID id,
            String reference,
            String method,
            String status,
            Amount amount,
            String receiptNumber,
            Instant createdAt,
            String createdBy,
            Instant confirmedAt,
            Map<String, Link> _links) {

        static InvoicePaymentView of(PaymentRequest payment, Instant now) {
            return new InvoicePaymentView(payment.id(), payment.reference(), payment.method(),
                    payment.effectiveStatus(now).name(), Amount.of(payment.amount(), payment.currency()),
                    payment.details().receiptNumber(), payment.createdAt(), payment.createdBy(),
                    payment.confirmedAt(), Map.of("self", new Link(PAYMENTS + "/" + payment.id())));
        }
    }

    /** Compte crédité par un moyen offert. */
    record MerchantView(String holderKind, String holderName, String accountCode) {}

    /** Moyen offert et compte crédité. */
    record MethodOfferView(String method, MerchantView merchant) {}

    /** Paiement que l'acteur peut demander pour l'échéance. */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    record InvoiceProposalView(
            Amount amount, int instalment, int instalments, String payerPhone, List<MethodOfferView> methods) {

        static InvoiceProposalView of(Proposal proposal) {
            return new InvoiceProposalView(Amount.of(proposal.amount(), proposal.currency()), proposal.instalment(),
                    proposal.instalments(), proposal.payerPhone(), proposal.methods().stream()
                            .map(offer -> new MethodOfferView(offer.method(), new MerchantView(
                                    offer.merchant().holderKind(), offer.merchant().holderName(),
                                    offer.merchant().accountCode())))
                            .toList());
        }
    }

    /**
     * Gabarits HAL-FORMS permis sur une quittance : requestPayment (demande de paiement de l'échéance, à envoyer avec
     * son invoiceId) et recordInvoiceRefund (remboursement effectué), titrés dans la langue de la réponse.
     */
    static Map<String, HalFormsTemplate> invoiceTemplates(Invoice invoice, Set<String> actions, String language) {
        boolean en = Languages.ENGLISH.equals(language);
        Map<String, HalFormsTemplate> all = new LinkedHashMap<>();
        all.put(PolicyInvoice.REQUEST_PAYMENT, new HalFormsTemplate("POST", PAYMENTS,
                en ? "Request the instalment payment" : "Demander le paiement de l'échéance", List.of(
                        new HalFormsTemplate.Property("method", true, "text", null),
                        new HalFormsTemplate.Property("payerPhone", false, "tel", 30),
                        new HalFormsTemplate.Property("externalReference", false, "text", 100),
                        new HalFormsTemplate.Property("bankName", false, "text", 100),
                        new HalFormsTemplate.Property("payerName", false, "text", 200))));
        all.put(PolicyInvoice.RECORD_REFUND, new HalFormsTemplate("POST",
                invoice(invoice.subjectId(), invoice.id()) + "/refund",
                en ? "Record the refund" : "Enregistrer le remboursement", List.of(
                        new HalFormsTemplate.Property("method", true, "text", null),
                        new HalFormsTemplate.Property("reference", true, "text", 100),
                        new HalFormsTemplate.Property("note", false, "textarea", 500))));
        all.keySet().retainAll(actions);
        return all;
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
            Map<String, JsonNode> answers,
            Instant startsAt,
            int term,
            LocalDate termStartsOn,
            LocalDate endsOn,
            int termMonths,
            Amount total,
            PremiumView premium,
            @JsonInclude(JsonInclude.Include.NON_NULL) RenewalSummaryView renewal,
            Instant issuedAt,
            String issuedBy,
            List<InvoiceView> invoices,
            List<DocumentView> documents,
            long version,
            Map<String, Link> _links,
            @JsonInclude(JsonInclude.Include.NON_EMPTY) Map<String, HalFormsTemplate> _templates) {

        static PolicyView of(Policy policy, PolicyStatus status, String productName, List<Invoice> invoices,
                Map<UUID, InvoiceFollowUp> followUps, List<StoredDocument> documents, Set<String> actions,
                PolicyRenewal renewal, String language, LocalDate today) {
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
                    policy.plan(), policy.options(), policy.inputs(), policy.answers(), policy.startsAt(),
                    policy.term(), policy.termStartsOn(), policy.endsOn(), policy.price().termMonths(),
                    Amount.of(policy.total(), policy.currency()), premiumOf(policy.price()),
                    renewal == null ? null : RenewalSummaryView.of(renewal), policy.issuedAt(), policy.issuedBy(), invoices.stream()
                            .map(item -> InvoiceView.of(item, today, followUps.get(item.id()))).toList(),
                    documents.stream().map(document -> DocumentView.of(policy.id(), document)).toList(),
                    policy.version(), links, templates(policy.id(), actions, language));
        }
    }

    /** Prime d'un prix de vente : prime nette, accessoires, taxes, arrondi et total TTC. */
    static PremiumView premiumOf(SalePrice price) {
        String currency = price.currency();
        var invoice = price.invoice();
        BigDecimal taxes = invoice.taxes().stream()
                .map(tax -> tax.amount())
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        return new PremiumView(Amount.of(invoice.netPremium(), currency), Amount.of(invoice.policyFee(), currency),
                Amount.of(taxes, currency), Amount.of(invoice.rounding(), currency),
                Amount.of(invoice.total(), currency));
    }

    /**
     * Gabarits HAL-FORMS des actions de gestion permises (endorsePolicy, simulateCancellation, cancel, suspend,
     * reinstate, simulateAnnulment, annul, issueDuplicate, preparePolicyRenewal, declinePolicyRenewal), dans cet ordre,
     * titrés dans la langue de la réponse.
     */
    static Map<String, HalFormsTemplate> templates(UUID policyId, Set<String> actions, String language) {
        boolean en = Languages.ENGLISH.equals(language);
        String self = policy(policyId);
        HalFormsTemplate.Property effectiveOn = new HalFormsTemplate.Property("effectiveOn", true, "date", null);
        HalFormsTemplate.Property reason = new HalFormsTemplate.Property("reason", true, "text", null);
        HalFormsTemplate.Property note = new HalFormsTemplate.Property("note", false, "textarea",
                PolicyLifecycle.NOTE_MAX);
        Map<String, HalFormsTemplate> all = new LinkedHashMap<>();
        all.put(PolicyLifecycle.ENDORSE, new HalFormsTemplate("POST", self + "/endorsements",
                en ? "Endorse the policy" : "Modifier le contrat", List.of(effectiveOn, reason,
                        new HalFormsTemplate.Property("plan", false, "text", null), note)));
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
        all.put(PolicyRenewals.PREPARE, new HalFormsTemplate("POST", self + "/renewals",
                en ? "Prepare the renewal" : "Préparer le renouvellement", List.of(note)));
        all.put(PolicyRenewals.DECLINE, new HalFormsTemplate("POST", self + "/non-renewal",
                en ? "Do not renew" : "Ne pas renouveler", List.of(reason, note)));
        all.keySet().retainAll(actions);
        return all;
    }

    /** Quittance de remboursement à émettre : prime nette, accessoires, taxes, arrondi et total. */
    record RefundDueView(Amount netPremium, Amount policyFee, Amount taxes, Amount rounding, Amount total) {

        static RefundDueView of(Lines lines, String currency) {
            return lines == null ? null : new RefundDueView(Amount.of(lines.netPremium(), currency),
                    Amount.of(lines.policyFee(), currency), Amount.of(lines.taxes(), currency),
                    Amount.of(lines.rounding(), currency), Amount.of(lines.total(), currency));
        }
    }

    /** Résiliation simulée, avec le remboursement à émettre et le nombre d'échéances annulées. */
    record CancellationSimulationView(
            LocalDate effectiveOn,
            String reason,
            Amount refund,
            long unexpiredDays,
            long termDays,
            Instant attestationRevokedFrom,
            String statusAfter,
            @JsonInclude(JsonInclude.Include.NON_NULL) RefundDueView refundDue,
            int cancelledInvoices) {

        static CancellationSimulationView of(CancellationSimulation simulation) {
            Refund refund = simulation.refund();
            return new CancellationSimulationView(simulation.effectiveOn(), simulation.reason().name(),
                    Amount.of(refund.amount(), refund.currency()), refund.unexpiredDays(), refund.termDays(),
                    simulation.attestationRevokedFrom(), simulation.statusAfter().name(),
                    RefundDueView.of(simulation.refundDue(), refund.currency()), simulation.cancelledInvoices());
        }
    }

    /** Annulation simulée, avec le remboursement à émettre et le nombre d'échéances annulées. */
    record AnnulmentSimulationView(
            String reason,
            Amount refund,
            Instant attestationRevokedAt,
            String statusAfter,
            @JsonInclude(JsonInclude.Include.NON_NULL) RefundDueView refundDue,
            int cancelledInvoices) {

        static AnnulmentSimulationView of(AnnulmentSimulation simulation) {
            return new AnnulmentSimulationView(simulation.reason().name(),
                    Amount.of(simulation.refund(), simulation.currency()), simulation.attestationRevokedAt(),
                    simulation.statusAfter().name(), RefundDueView.of(simulation.refundDue(), simulation.currency()),
                    simulation.cancelledInvoices());
        }
    }

    /** Règle de souscription déclenchée, message dans la langue de la réponse. */
    record RuleView(String code, String effect, String message, @JsonInclude(JsonInclude.Include.NON_NULL) Integer level) {

        static RuleView of(SalePrice.SaleRule rule, String language) {
            return new RuleView(rule.code(), rule.effect(), rule.message().in(language), rule.level());
        }
    }

    /** Réponse changée par l'avenant : question, son libellé dans la langue de la réponse, valeur avant et après. */
    record EndorsementChangeView(String question, String label, JsonNode before, JsonNode after) {

        static List<EndorsementChangeView> of(List<EndorsementChanges.Change> changes, Offer offer, String language) {
            return changes.stream()
                    .map(change -> new EndorsementChangeView(change.question(),
                            PolicyDocuments.questionLabel(offer, change.question(), language), change.before(),
                            change.after()))
                    .toList();
        }
    }

    /** Différence de prime au prorata, sans accessoires : positive pour une prime complémentaire, négative sinon. */
    static PremiumView premiumChange(EndorsementPremium.Lines lines, String currency) {
        return new PremiumView(Amount.of(lines.netPremium(), currency),
                Amount.of(BigDecimal.ZERO.setScale(lines.total().scale()), currency), Amount.of(lines.taxes(), currency),
                Amount.of(lines.rounding(), currency), Amount.of(lines.total(), currency));
    }

    /** Avenant simulé : changements, formule et garanties, prime annuelle avant et après, différence au prorata. */
    record EndorsementSimulationView(
            LocalDate effectiveOn,
            String reason,
            List<EndorsementChangeView> changes,
            String planBefore,
            String planAfter,
            List<String> optionsBefore,
            List<String> optionsAfter,
            Amount annualPremiumBefore,
            Amount annualPremiumAfter,
            PremiumView premiumChange,
            List<RuleView> warnings,
            boolean newAttestation) {

        static EndorsementSimulationView of(EndorsementSimulation simulation, String language) {
            String currency = simulation.priceAfter().currency();
            return new EndorsementSimulationView(simulation.effectiveOn(), simulation.reason().name(),
                    EndorsementChangeView.of(simulation.changes(), simulation.offer(), language),
                    simulation.planBefore(), simulation.planAfter(), simulation.optionsBefore(),
                    simulation.optionsAfter(), Amount.of(simulation.priceBefore().invoice().total(), currency),
                    Amount.of(simulation.priceAfter().invoice().total(), currency),
                    PolicyViews.premiumChange(simulation.premium(), currency),
                    simulation.warnings().stream().map(rule -> RuleView.of(rule, language)).toList(),
                    simulation.newAttestation());
        }
    }

    /** Avenant d'une transaction ENDORSEMENT : ce qui a changé, les primes et la quittance émise (s'il y en a une). */
    record EndorsementView(
            String reason,
            List<EndorsementChangeView> changes,
            String planBefore,
            String planAfter,
            List<String> optionsBefore,
            List<String> optionsAfter,
            Amount annualPremiumBefore,
            Amount annualPremiumAfter,
            PremiumView premiumChange,
            @JsonInclude(JsonInclude.Include.NON_NULL) Link invoice) {

        static EndorsementView of(UUID policyId, PolicyEndorsement endorsement, Offer offer, String language) {
            String currency = endorsement.priceAfter().currency();
            return new EndorsementView(endorsement.reason().name(),
                    EndorsementChangeView.of(endorsement.changes(), offer, language), endorsement.planBefore(),
                    endorsement.planAfter(), endorsement.optionsBefore(), endorsement.optionsAfter(),
                    Amount.of(endorsement.priceBefore().invoice().total(), currency),
                    Amount.of(endorsement.priceAfter().invoice().total(), currency),
                    PolicyViews.premiumChange(endorsement.premium(), currency),
                    endorsement.invoiceId() == null ? null
                            : new Link(PolicyViews.invoice(policyId, endorsement.invoiceId())));
        }
    }

    /**
     * Transaction du contrat, avec le lien de son avenant ({@code endorsement}) ou de son duplicata ({@code document}) ;
     * pour une transaction ENDORSEMENT, le détail de l'avenant.
     */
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
            @JsonInclude(JsonInclude.Include.NON_NULL) EndorsementView endorsement,
            LocalDate endsOn,
            Map<String, Link> _links) {

        static TransactionView of(PolicyTransaction transaction, PolicyEndorsements endorsements, String language) {
            PolicyEndorsement endorsement = endorsements.of(transaction.id());
            String rel = transaction.type() == PolicyTransactionType.DUPLICATE ? "document" : "endorsement";
            Map<String, Link> links = transaction.documentId() == null
                    ? Map.of()
                    : Map.of(rel, new Link(document(transaction.policyId(), transaction.documentId())));
            return new TransactionView(transaction.id(), transaction.sequence(), transaction.type().name(),
                    transaction.effectiveOn(), transaction.recordedAt(), transaction.recordedBy(), transaction.reason(),
                    transaction.note(), Amount.of(transaction.refund(), transaction.currency()),
                    transaction.duplicateOf() == null ? null : transaction.duplicateOf().name(),
                    endorsement == null ? null
                            : EndorsementView.of(transaction.policyId(), endorsement, endorsements.offer(), language),
                    transaction.endsOn(), links);
        }
    }

    /** Proposition de renouvellement en bref : terme, état, mode, période et prime TTC du terme. */
    record RenewalSummaryView(UUID id, int term, String state, String mode, LocalDate startsOn, LocalDate endsOn,
            Amount total) {

        static RenewalSummaryView of(PolicyRenewal renewal) {
            return new RenewalSummaryView(renewal.id(), renewal.term(), renewal.state().name(), renewal.mode().name(),
                    renewal.startsOn(), renewal.endsOn(), Amount.of(renewal.total(), renewal.currency()));
        }
    }

    /**
     * Proposition de renouvellement : terme, état, mode, période, version, formule, garanties, conditions revues (avec
     * leur libellé), prime du terme, note, préparation et décision.
     */
    record RenewalView(
            UUID id,
            int term,
            String state,
            String mode,
            LocalDate startsOn,
            LocalDate endsOn,
            String versionNumber,
            String plan,
            List<String> options,
            List<EndorsementChangeView> changes,
            Amount total,
            PremiumView premium,
            @JsonInclude(JsonInclude.Include.NON_NULL) String note,
            Instant preparedAt,
            String preparedBy,
            @JsonInclude(JsonInclude.Include.NON_NULL) Instant decidedAt,
            @JsonInclude(JsonInclude.Include.NON_NULL) String decidedBy,
            Map<String, Link> _links) {

        /** Vue de la proposition ; {@code offer} nomme les questions des conditions revues (nulle sans changement). */
        static RenewalView of(PolicyRenewal renewal, Offer offer, String language) {
            Map<String, Link> links = new LinkedHashMap<>();
            links.put("self", new Link(policy(renewal.policyId()) + "/renewal"));
            links.put("policy", new Link(policy(renewal.policyId())));
            return new RenewalView(renewal.id(), renewal.term(), renewal.state().name(), renewal.mode().name(),
                    renewal.startsOn(), renewal.endsOn(), renewal.versionNumber(), renewal.plan(), renewal.options(),
                    EndorsementChangeView.of(renewal.changes(), offer, language),
                    Amount.of(renewal.total(), renewal.currency()), premiumOf(renewal.price()), renewal.note(),
                    renewal.preparedAt(), renewal.preparedBy(), renewal.decidedAt(), renewal.decidedBy(), links);
        }
    }

    /**
     * Renouvellement simulé : terme, mode, période, version avant et après, prime TTC du terme courant et du terme
     * proposé (avec son détail), conditions revues et avertissements.
     */
    record RenewalSimulationView(
            int term,
            String mode,
            LocalDate startsOn,
            LocalDate endsOn,
            String versionBefore,
            String versionAfter,
            Amount premiumBefore,
            Amount premiumAfter,
            PremiumView premium,
            List<EndorsementChangeView> changes,
            List<RuleView> warnings) {

        static RenewalSimulationView of(RenewalSimulation simulation, String language) {
            return new RenewalSimulationView(simulation.term(), simulation.mode().name(), simulation.startsOn(),
                    simulation.endsOn(), simulation.versionBefore(), simulation.versionAfter(),
                    Amount.of(simulation.priceBefore().invoice().total(), simulation.priceBefore().currency()),
                    Amount.of(simulation.priceAfter().invoice().total(), simulation.priceAfter().currency()),
                    premiumOf(simulation.priceAfter()),
                    EndorsementChangeView.of(simulation.changes(), simulation.offer(), language),
                    simulation.warnings().stream().map(rule -> RuleView.of(rule, language)).toList());
        }
    }

    /**
     * Contrat du portefeuille « À renouveler » : terme courant, dernier jour couvert et jours restants, prime TTC du
     * terme et proposition ouverte (absente : à proposer).
     */
    record RenewalCandidateView(
            UUID id,
            String number,
            String status,
            PartyRef party,
            ProductRef product,
            String plan,
            int term,
            LocalDate termStartsOn,
            LocalDate endsOn,
            long daysLeft,
            Amount total,
            @JsonInclude(JsonInclude.Include.NON_NULL) RenewalSummaryView renewal,
            Map<String, Link> _links) {

        static RenewalCandidateView of(RenewalCandidate candidate, String productName, LocalDate today) {
            PolicySummary policy = candidate.policy();
            Map<String, Link> links = new LinkedHashMap<>();
            links.put("self", new Link(policy(policy.id())));
            if (candidate.renewal() != null) {
                links.put("renewal", new Link(policy(policy.id()) + "/renewal"));
            }
            return new RenewalCandidateView(policy.id(), policy.number(), policy.effectiveStatus(today).name(),
                    new PartyRef(policy.partyId(), policy.partyName()),
                    new ProductRef(policy.productCode(), productName, policy.versionNumber()), policy.plan(),
                    candidate.term(), candidate.termStartsOn(), policy.endsOn(),
                    java.time.temporal.ChronoUnit.DAYS.between(today, policy.endsOn()),
                    Amount.of(policy.total(), policy.currency()),
                    candidate.renewal() == null ? null : RenewalSummaryView.of(candidate.renewal()), links);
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
