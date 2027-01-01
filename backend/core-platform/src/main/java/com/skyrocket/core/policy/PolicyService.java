package com.skyrocket.core.policy;

import com.skyrocket.core.attestation.Attestation;
import com.skyrocket.core.attestation.AttestationRequest;
import com.skyrocket.core.attestation.Attestations;
import com.skyrocket.core.audit.AuditEntry;
import com.skyrocket.core.audit.AuditRecord;
import com.skyrocket.core.audit.AuditTrail;
import com.skyrocket.core.billing.CommissionLine;
import com.skyrocket.core.billing.CommissionTermsOfSale;
import com.skyrocket.core.billing.Commissions;
import com.skyrocket.core.billing.Invoice;
import com.skyrocket.core.billing.InvoiceKind;
import com.skyrocket.core.billing.InvoiceStatus;
import com.skyrocket.core.billing.Invoices;
import com.skyrocket.core.billing.PaymentRequest;
import com.skyrocket.core.billing.PaymentService;
import com.skyrocket.core.billing.PaymentService.Proposal;
import com.skyrocket.core.common.web.CursorPage;
import com.skyrocket.core.common.security.Actor;
import com.skyrocket.core.common.tenancy.TenantContext;
import com.skyrocket.core.docai.DocumentPieces;
import com.skyrocket.core.document.Documents;
import com.skyrocket.core.document.StoredDocument;
import com.skyrocket.core.evidence.EvidenceDocument;
import com.skyrocket.core.evidence.EvidenceFiles;
import com.skyrocket.core.evidence.EvidenceRecord;
import com.skyrocket.core.org.Branding;
import com.skyrocket.core.party.Party;
import com.skyrocket.core.party.PartyService;
import com.skyrocket.core.product.Offer;
import com.skyrocket.core.product.ProductOffers;
import com.skyrocket.core.quote.Quote;
import com.skyrocket.core.quote.QuoteService;
import com.skyrocket.kernel.error.BusinessException;
import com.skyrocket.kernel.error.ErrorCode;
import com.skyrocket.kernel.error.LocalizedMessage;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.LongConsumer;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Contrats (§5.6) : émission depuis le devis prêt à émettre et payé (§5.1 étape 11), avec la quittance de la première
 * échéance dans la même transaction (§8.3), et lecture. La garantie commence au plus tôt au paiement confirmé (§5.4,
 * règle de la zone CIMA, la règle guinéenne étant à confirmer) : au plus tard de la date d'effet du devis à 00:00 UTC et
 * de l'horodatage du paiement ; elle court jusqu'au dernier jour couvert, la veille du même jour {@code termMonths}
 * mois plus tard.
 */
@Service
public class PolicyService {

    static final String OBJECT_TYPE = "POLICY";
    static final String QUOTE = "QUOTE";
    static final String UNDERWRITER = "UNDERWRITER";
    static final String TENANT_ADMIN = "TENANT_ADMIN";
    static final String[] READERS = {UNDERWRITER, "BROKER", "CLAIMS_HANDLER", TENANT_ADMIN};
    static final String PLATE_QUESTION = "immatriculation";

    private final PolicyRepository policies;
    private final QuoteService quotes;
    private final PaymentService payments;
    private final Invoices invoices;
    private final PartyService parties;
    private final AuditTrail audit;
    private final Documents documents;
    private final EvidenceFiles evidence;
    private final Branding branding;
    private final ProductOffers offers;
    private final Attestations attestations;
    private final DocumentPieces pieces;
    private final ApplicationEventPublisher events;
    private final PolicyLedger ledger;
    private final ReceivablesPortfolio receivables;
    private final Commissions commissions;
    private final Clock clock = Clock.systemUTC();

    PolicyService(PolicyRepository policies, QuoteService quotes, PaymentService payments, Invoices invoices,
            PartyService parties, AuditTrail audit, Documents documents, EvidenceFiles evidence, Branding branding,
            ProductOffers offers, Attestations attestations, DocumentPieces pieces, ApplicationEventPublisher events,
            PolicyLedger ledger, ReceivablesPortfolio receivables, Commissions commissions) {
        this.policies = policies;
        this.quotes = quotes;
        this.payments = payments;
        this.invoices = invoices;
        this.parties = parties;
        this.audit = audit;
        this.documents = documents;
        this.evidence = evidence;
        this.branding = branding;
        this.offers = offers;
        this.attestations = attestations;
        this.pieces = pieces;
        this.events = events;
        this.ledger = ledger;
        this.receivables = receivables;
        this.commissions = commissions;
    }

    /**
     * Émet le contrat du devis : agent souscripteur ou administrateur, devis {@code READY_TO_BIND} (verrouillé pendant
     * l'émission, version vérifiée par {@code quotePrecondition}), pièces obligatoires du dossier validées (409
     * {@code DOCUMENTS_INCOMPLETE} sinon), première échéance payée (409 {@code PAYMENT_REQUIRED} sinon). Le devis
     * devient {@code BOUND} ; l'attestation d'assurance est délivrée dans la même transaction (503
     * {@code ATTESTATION_UNAVAILABLE} sans clé de vérification) ; le contrat est rattaché à l'organisation intermédiaire
     * de l'auteur du devis et chaque échéance a sa ligne de commission (ADR-0050) ; journal {@code policy.issued},
     * {@code commission.computed} et {@code quote.bound}.
     */
    @Transactional
    public Policy bind(Actor actor, UUID quoteId, LongConsumer quotePrecondition) {
        actor.requireAnyRole(UNDERWRITER, TENANT_ADMIN);
        AtomicReference<Policy> issued = new AtomicReference<>();
        quotes.bind(actor, quoteId, quotePrecondition, quote -> {
            Policy policy = issue(actor, quote);
            issued.set(policy);
            return new Quote.Binding(policy.id(), policy.number(), policy.issuedAt(), actor.username());
        });
        return issued.get();
    }

    private Policy issue(Actor actor, Quote quote) {
        pieces.requireComplete(quote);
        PaymentRequest payment = payments.confirmedPayment(quote.id())
                .orElseThrow(() -> new BusinessException(ErrorCode.PAYMENT_REQUIRED, LocalizedMessage.of(
                        "Le devis " + quote.reference() + " n'est pas payé : le contrat s'émet une fois la première"
                                + " échéance confirmée (espèces encaissées, virement ou chèque validé, Orange Money"
                                + " confirmé).",
                        "Quote " + quote.reference() + " is not paid: the policy is issued once the first instalment"
                                + " is confirmed (cash collected, transfer or cheque validated, Orange Money"
                                + " confirmed).")));
        Instant now = clock.instant();
        Instant effective = quote.effectiveDate().atStartOfDay(ZoneOffset.UTC).toInstant();
        Instant startsAt = payment.confirmedAt().isAfter(effective) ? payment.confirmedAt() : effective;
        LocalDate start = startsAt.atZone(ZoneOffset.UTC).toLocalDate();
        LocalDate endsOn = start.plusMonths(quote.price().termMonths()).minusDays(1);
        Party party = parties.find(actor, quote.partyId());
        String partyName = party.displayName();
        Policy policy = policies.insert(new Policy(null, policies.nextNumber(now.atZone(ZoneOffset.UTC).getYear()),
                quote.id(), quote.reference(), quote.partyId(), partyName, quote.productCode(), quote.versionNumber(),
                quote.plan(), quote.options(), quote.inputs(), quote.answers(), quote.price(), startsAt, start, 1, endsOn,
                PolicyStatus.IN_FORCE,
                now, actor.username(), payment.id(), 0));
        ledger.record(policy, new PolicyTransaction(null, policy.id(), 1, PolicyTransactionType.NEW_BUSINESS, start, now,
                actor.username(), null, null, null, policy.currency(), endsOn, null, null),
                PolicyTimeline.issued(start, endsOn));
        List<Invoice> schedule = invoices.issueSchedule(OBJECT_TYPE, policy.id(), policy.number(), policy.partyId(),
                quote.price(), quote.effectiveDate(), payment, now, actor.username());
        Invoice invoice = schedule.getFirst();
        commissions.assign(actor, OBJECT_TYPE, policy.id(), quote.createdBy());
        commissions.record(actor, policy.id(), new CommissionTermsOfSale(quote.productCode(), quote.versionNumber(),
                quote.price(), now.atZone(ZoneOffset.UTC).toLocalDate()), schedule, now);
        String language = party.preferredLanguage();
        String brand = branding.current().displayName();
        Offer offer = offers.offer(quote.productCode(), quote.versionNumber());
        List<StoredDocument> issued = new java.util.ArrayList<>(
                issueDocuments(actor, quote, party, policy, invoice, now, language, brand, offer));
        Attestations.Issued attestation = attestations.issue(actor, new AttestationRequest(policy.id(),
                policy.number(), partyName, plate(quote), offer.productName().in(language), startsAt, endsOn, brand,
                language, now));
        issued.add(attestation.document());
        evidence.record(new EvidenceRecord(QUOTE, quote.id(), quote.reference(), "POLICY_ISSUED", actor, null, null,
                issued.stream()
                        .map(document -> new EvidenceDocument(document.kind(), document.fileName(), document.sha256()))
                        .toList(),
                Map.of("policy", policy.number(), "invoice", invoice.number(), "payment", payment.reference(),
                        "attestation", attestation.attestation().number())));
        Map<String, Object> details = new LinkedHashMap<>();
        details.put("quote", quote.reference());
        details.put("payment", payment.reference());
        details.put("invoice", invoice.number());
        details.put("attestation", attestation.attestation().number());
        details.put("startsAt", startsAt.toString());
        details.put("endsOn", endsOn.toString());
        details.put("total", policy.total().toPlainString());
        details.put("currency", policy.currency());
        audit.record(new AuditRecord("policy.issued", OBJECT_TYPE, policy.id(), policy.number(), actor, details));
        events.publishEvent(new PolicyIssued(policy.id(), policy.partyId(), policy.number(), start, endsOn,
                attestations.verificationUrl(attestation.attestation())));
        return policy;
    }

    /**
     * Conditions particulières et quittance, dans la langue préférée du client, à la marque du locataire, rendues et
     * stockées dans la transaction d'émission.
     */
    private List<StoredDocument> issueDocuments(Actor actor, Quote quote, Party party, Policy policy, Invoice invoice,
            Instant at, String language, String brand, Offer offer) {
        StoredDocument schedule = documents.generate(OBJECT_TYPE, policy.id(), PolicyDocuments.SCHEDULE,
                PolicyDocuments.scheduleFileName(policy, language),
                PolicyDocuments.schedule(brand, language, policy, party, quote, offer), at, actor.username());
        StoredDocument receipt = documents.generate(OBJECT_TYPE, policy.id(), PolicyDocuments.INVOICE,
                PolicyDocuments.invoiceFileName(invoice, language),
                PolicyDocuments.invoice(brand, language, invoice, policy), at, actor.username());
        invoices.attachDocument(invoice.id(), receipt.id());
        return List.of(schedule, receipt);
    }

    /**
     * Immatriculation déclarée au devis : réponse textuelle à la question de code {@value #PLATE_QUESTION} (convention
     * des produits automobiles, ADR-0039) ; absente sinon.
     */
    static String plate(Quote quote) {
        tools.jackson.databind.JsonNode answer = quote.answers().get(PLATE_QUESTION);
        if (answer == null || !answer.isString() || answer.asString().isBlank()) {
            return null;
        }
        return answer.asString().strip();
    }

    /** Attestation la plus récente du contrat (rôles de lecture des contrats) ; vide si le contrat n'en a pas. */
    @Transactional(readOnly = true)
    public Optional<Attestation> attestation(Actor actor, UUID id) {
        return attestations.forPolicy(actor, find(actor, id).id());
    }

    /** Contrat du locataire courant : rôles de lecture des devis ; 404 s'il est inconnu. */
    @Transactional(readOnly = true)
    public Policy find(Actor actor, UUID id) {
        actor.requireAnyRole(READERS);
        return existing(id);
    }

    /** Contrats du filtre, les plus récents d'abord ; {@code after} est l'identifiant du dernier contrat lu. */
    @Transactional(readOnly = true)
    public List<PolicySummary> list(Actor actor, PolicyFilter filter, int limit, String after) {
        actor.requireAnyRole(READERS);
        TenantContext.require();
        return policies.list(filter, limit, after);
    }

    /** Quittances du contrat, par échéance. */
    @Transactional(readOnly = true)
    public List<Invoice> invoices(Actor actor, UUID id) {
        return invoices.forSubject(OBJECT_TYPE, find(actor, id).id());
    }

    /** Lignes de commission du contrat visibles de l'acteur (ADR-0050) ; 404 pour un contrat inconnu. */
    @Transactional(readOnly = true)
    public List<CommissionLine> commissions(Actor actor, UUID id) {
        return commissions.forSubject(actor, find(actor, id).id());
    }

    /** Noms des organisations intermédiaires des lignes, par code. */
    @Transactional(readOnly = true)
    public Map<String, String> intermediaryNames(List<CommissionLine> lines) {
        return commissions.names(lines);
    }

    /** Documents du contrat (conditions particulières, quittance, attestation), du plus ancien au plus récent. */
    @Transactional(readOnly = true)
    public List<StoredDocument> documents(Actor actor, UUID id) {
        return documents.list(OBJECT_TYPE, find(actor, id).id());
    }

    /** Un document du contrat avec ses octets ; 404 pour un document inconnu ou d'un autre contrat. */
    @Transactional(readOnly = true)
    public PolicyDocument document(Actor actor, UUID id, UUID documentId) {
        return documentOf(find(actor, id), documentId);
    }

    /**
     * Quittance {@code invoiceId} du contrat, avec ses demandes de paiement, le paiement que l'acteur peut en demander
     * (une échéance émise) et le remboursement qu'il peut enregistrer (administrateur, remboursement émis).
     *
     * @throws BusinessException 404 pour un contrat inconnu ou une quittance d'un autre contrat
     */
    @Transactional(readOnly = true)
    public PolicyInvoice invoice(Actor actor, UUID id, UUID invoiceId) {
        Policy policy = find(actor, id);
        return described(actor, policy, invoiceOf(policy, invoiceId));
    }

    /**
     * Enregistre le remboursement effectué de la quittance {@code invoiceId} du contrat (administrateur du locataire),
     * par virement, chèque ou Orange Money, sous la référence de l'opération.
     *
     * @throws BusinessException 400, 403, 404 (contrat inconnu, quittance d'un autre contrat), 409 si la quittance
     *     n'est pas un remboursement émis, 412 si la version ne correspond pas
     */
    @Transactional
    public PolicyInvoice recordInvoiceRefund(Actor actor, UUID id, UUID invoiceId, LongConsumer ifMatch, String method,
            String reference, String note) {
        Policy policy = find(actor, id);
        Invoice invoice = invoiceOf(policy, invoiceId);
        return described(actor, policy, invoices.recordRefund(actor, invoice.id(), ifMatch, method, reference, note,
                clock.instant()));
    }

    private PolicyInvoice described(Actor actor, Policy policy, Invoice invoice) {
        Proposal proposal = payments.invoiceProposal(actor, invoice.id()).orElse(null);
        Set<String> actions = new LinkedHashSet<>();
        if (proposal != null) {
            actions.add(PolicyInvoice.REQUEST_PAYMENT);
        }
        if (actor.has(TENANT_ADMIN) && invoice.kind() == InvoiceKind.REFUND
                && invoice.status() == InvoiceStatus.ISSUED) {
            actions.add(PolicyInvoice.RECORD_REFUND);
        }
        return new PolicyInvoice(invoice, payments.listForInvoice(actor, invoice.id()), proposal, actions,
                receivables.followUps(policy, List.of(invoice)).get(invoice.id()));
    }

    private Invoice invoiceOf(Policy policy, UUID invoiceId) {
        return invoices.forSubject(OBJECT_TYPE, policy.id()).stream()
                .filter(invoice -> invoice.id().equals(invoiceId))
                .findFirst()
                .orElseThrow(() -> new BusinessException(ErrorCode.RESOURCE_NOT_FOUND, LocalizedMessage.of(
                        "Aucune quittance " + invoiceId + " pour le contrat " + policy.number() + ".",
                        "No invoice " + invoiceId + " for policy " + policy.number() + ".")));
    }

    private PolicyDocument documentOf(Policy policy, UUID documentId) {
        StoredDocument document = documents.find(documentId)
                .filter(found -> OBJECT_TYPE.equals(found.subjectType()) && policy.id().equals(found.subjectId()))
                .orElseThrow(() -> new BusinessException(ErrorCode.RESOURCE_NOT_FOUND, LocalizedMessage.of(
                        "Aucun document " + documentId + " pour le contrat " + policy.number() + ".",
                        "No document " + documentId + " for policy " + policy.number() + ".")));
        return new PolicyDocument(document, documents.content(document.id()).orElseThrow());
    }

    /** Contrats du client de l'espace client, les plus récents d'abord ; sans rôle du back-office. */
    @Transactional(readOnly = true)
    public List<PolicySummary> listForCustomer(CustomerScope scope, int limit, String after) {
        TenantContext.require();
        return policies.listForParties(scope.partyIds(), limit, after);
    }

    /** Contrat du client de l'espace client ; vide s'il est inconnu ou d'un autre client. */
    @Transactional(readOnly = true)
    public Optional<Policy> findForCustomer(CustomerScope scope, UUID id) {
        TenantContext.require();
        return policies.find(id).filter(policy -> scope.partyIds().contains(policy.partyId()));
    }

    /** Quittances d'un contrat du client ; 404 pour le contrat d'un autre client. */
    @Transactional(readOnly = true)
    public List<Invoice> invoicesForCustomer(CustomerScope scope, UUID id) {
        return invoices.forSubject(OBJECT_TYPE, owned(scope, id).id());
    }

    /**
     * Suivi des échéances d'un contrat du client (relances, procédure de non-paiement et dates prévues), par
     * quittance ; 404 pour le contrat d'un autre client.
     */
    @Transactional(readOnly = true)
    public Map<UUID, InvoiceFollowUp> invoiceFollowUpsForCustomer(CustomerScope scope, UUID id) {
        Policy policy = owned(scope, id);
        return receivables.followUps(policy, invoices.forSubject(OBJECT_TYPE, policy.id()));
    }

    /** Documents d'un contrat du client ; 404 pour le contrat d'un autre client. */
    @Transactional(readOnly = true)
    public List<StoredDocument> documentsForCustomer(CustomerScope scope, UUID id) {
        return documents.list(OBJECT_TYPE, owned(scope, id).id());
    }

    /** Un document d'un contrat du client avec ses octets ; 404 pour un autre contrat ou un autre client. */
    @Transactional(readOnly = true)
    public PolicyDocument documentForCustomer(CustomerScope scope, UUID id, UUID documentId) {
        return documentOf(owned(scope, id), documentId);
    }

    /** Attestation la plus récente d'un contrat du client ; 404 pour le contrat d'un autre client. */
    @Transactional(readOnly = true)
    public Optional<Attestation> attestationForCustomer(CustomerScope scope, UUID id) {
        return attestations.forCustomerPolicy(owned(scope, id).id());
    }

    private Policy owned(CustomerScope scope, UUID id) {
        return findForCustomer(scope, id).orElseThrow(() -> unknown(id));
    }

    /** Journal du contrat, du plus récent au plus ancien. */
    @Transactional(readOnly = true)
    public List<AuditEntry> history(Actor actor, UUID id) {
        Policy policy = find(actor, id);
        return audit.entriesFor(OBJECT_TYPE, policy.id(), CursorPage.Request.of(null, 200, 200, 200));
    }

    public LocalDate today() {
        return LocalDate.now(clock);
    }

    private Policy existing(UUID id) {
        TenantContext.require();
        return policies.find(id).orElseThrow(() -> unknown(id));
    }

    private static BusinessException unknown(UUID id) {
        return new BusinessException(ErrorCode.RESOURCE_NOT_FOUND,
                LocalizedMessage.of("Aucun contrat " + id + " dans votre locataire.",
                        "No policy " + id + " in your tenant."));
    }
}
