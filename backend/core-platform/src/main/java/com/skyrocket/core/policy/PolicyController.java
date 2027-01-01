package com.skyrocket.core.policy;

import com.skyrocket.core.billing.CommissionLine;
import com.skyrocket.core.billing.Invoice;
import com.skyrocket.core.common.security.Actor;
import com.skyrocket.core.common.web.CursorPage;
import com.skyrocket.core.common.web.EntityTags;
import com.skyrocket.core.common.web.Languages;
import com.skyrocket.core.product.ProductOffers;
import com.skyrocket.kernel.error.BusinessException;
import com.skyrocket.kernel.error.ErrorCode;
import com.skyrocket.kernel.error.FieldViolation;
import com.skyrocket.kernel.error.LocalizedMessage;
import jakarta.servlet.http.HttpServletRequest;
import java.net.URI;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.LongConsumer;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.JsonNode;

/** Émission et lecture des contrats (§5.6, contrat {@code policy.yaml}). */
@RestController
class PolicyController {

    static final int DEFAULT_LIMIT = 50;
    static final int MAX_LIMIT = 200;

    private final PolicyService service;
    private final PolicyLifecycle lifecycle;
    private final PolicyRenewals renewals;
    private final ProductOffers offers;
    private final ReceivablesPortfolio portfolio;

    PolicyController(PolicyService service, PolicyLifecycle lifecycle, PolicyRenewals renewals,
            ProductOffers offers, ReceivablesPortfolio portfolio) {
        this.service = service;
        this.lifecycle = lifecycle;
        this.renewals = renewals;
        this.offers = offers;
        this.portfolio = portfolio;
    }

    /** Renouvellement à simuler ou à proposer : réponses contractuelles revues (les autres restent), note. */
    record RenewalBody(Map<String, JsonNode> answers, String note) {

        RenewalInput toInput() {
            return new RenewalInput(answers == null ? Map.of() : answers, note);
        }
    }

    /** Non-renouvellement à enregistrer : motif et note. */
    record NonRenewalBody(String reason, String note) {}

    /** Résiliation à simuler. */
    record SimulationInput(LocalDate effectiveOn, String reason) {}

    /** Résiliation ou suspension à enregistrer. */
    record ActionInput(LocalDate effectiveOn, String reason, String note) {}

    /** Remise en vigueur à enregistrer. */
    record ReinstatementInput(LocalDate effectiveOn, Boolean extendTerm) {}

    /** Annulation à simuler ou à enregistrer. */
    record AnnulmentInput(String reason, String note) {}

    /** Duplicata à délivrer. */
    record DuplicateInput(String document, String reason, String note) {}

    /** Remboursement effectué à enregistrer. */
    record RefundInput(String method, String reference, String note) {}

    /** Avenant demandé : date d'effet, motif, formule et garanties (absentes = inchangées), réponses changées, note. */
    record EndorsementBody(LocalDate effectiveOn, String reason, String plan, List<String> options,
            Map<String, JsonNode> answers, String note) {

        EndorsementInput toInput() {
            return new EndorsementInput(effectiveOn, PolicyController.reason(EndorsementReason.class, reason), plan,
                    options,
                    answers == null ? Map.of() : answers, note);
        }
    }

    @PostMapping(path = "/api/v1/quotes/{id}/bind", produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<PolicyViews.PolicyView> bindQuote(@PathVariable UUID id, HttpServletRequest request) {
        Actor actor = Actor.current();
        Policy policy = service.bind(actor, id,
                current -> EntityTags.requireMatch(request, current, "/api/v1/quotes/" + id));
        return ResponseEntity.created(URI.create(PolicyViews.policy(policy.id())))
                .eTag(EntityTags.of(policy.version()))
                .body(view(actor, policy, Languages.resolve(request)));
    }

    @GetMapping(path = PolicyViews.POLICIES, produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<CursorPage<PolicyViews.PolicySummaryView>> listPolicies(
            @RequestParam(required = false) UUID partyId,
            @RequestParam(required = false) UUID quoteId,
            @RequestParam(required = false) String cursor,
            @RequestParam(required = false) Integer limit,
            HttpServletRequest request) {
        CursorPage.Request page = CursorPage.Request.of(cursor, limit, DEFAULT_LIMIT, MAX_LIMIT);
        String after = page.afterAs(value -> UUID.fromString(value).toString());
        List<PolicySummary> rows = service.list(Actor.current(), new PolicyFilter(partyId, quoteId), page.fetchSize(),
                after);
        CursorPage<PolicySummary> policies = CursorPage.of(rows, page, policy -> policy.id().toString(), request);
        String language = Languages.resolve(request);
        Map<String, String> names = new HashMap<>();
        return ResponseEntity.ok(new CursorPage<>(
                policies.items().stream()
                        .map(policy -> PolicyViews.PolicySummaryView.of(policy,
                                policy.effectiveStatus(service.today()),
                                productName(policy.productCode(), policy.versionNumber(), language, names)))
                        .toList(),
                policies.nextCursor(),
                policies._links()));
    }

    @GetMapping(path = PolicyViews.POLICIES + "/{id}", produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<PolicyViews.PolicyView> getPolicy(@PathVariable UUID id, HttpServletRequest request) {
        Actor actor = Actor.current();
        Policy policy = service.find(actor, id);
        return ResponseEntity.ok()
                .eTag(EntityTags.of(policy.version()))
                .body(view(actor, policy, Languages.resolve(request)));
    }

    @GetMapping(path = PolicyViews.POLICIES + "/{id}/documents/{documentId}", produces = MediaType.APPLICATION_PDF_VALUE)
    ResponseEntity<byte[]> getPolicyDocument(@PathVariable UUID id, @PathVariable UUID documentId) {
        PolicyDocument document = service.document(Actor.current(), id, documentId);
        return ResponseEntity.ok()
                .contentType(MediaType.parseMediaType(document.document().mediaType()))
                .header(HttpHeaders.CONTENT_DISPOSITION,
                        ContentDisposition.attachment().filename(document.document().fileName()).build().toString())
                .body(document.content());
    }

    @GetMapping(path = PolicyViews.POLICIES + "/{id}/transactions", produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<CursorPage<PolicyViews.TransactionView>> listPolicyTransactions(
            @PathVariable UUID id,
            @RequestParam(required = false) String cursor,
            @RequestParam(required = false) Integer limit,
            HttpServletRequest request) {
        CursorPage.Request page = CursorPage.Request.of(cursor, limit, DEFAULT_LIMIT, MAX_LIMIT);
        Integer after = page.afterAs(Integer::valueOf);
        Actor actor = Actor.current();
        List<PolicyTransaction> rows = lifecycle.transactions(actor, id, after, page.fetchSize());
        CursorPage<PolicyTransaction> transactions = CursorPage.of(rows, page,
                transaction -> String.valueOf(transaction.sequence()), request);
        PolicyEndorsements endorsements = transactions.items().stream()
                .anyMatch(transaction -> transaction.type() == PolicyTransactionType.ENDORSEMENT)
                ? lifecycle.endorsements(actor, id)
                : PolicyEndorsements.NONE;
        String language = Languages.resolve(request);
        return ResponseEntity.ok(new CursorPage<>(
                transactions.items().stream()
                        .map(transaction -> PolicyViews.TransactionView.of(transaction, endorsements, language))
                        .toList(),
                transactions.nextCursor(),
                transactions._links()));
    }

    @GetMapping(path = PolicyViews.POLICIES + "/{id}/coverage", produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<PolicyViews.CoverageView> getPolicyCoverage(
            @PathVariable UUID id,
            @RequestParam(required = false) LocalDate on,
            @RequestParam(required = false) Instant asOf,
            HttpServletRequest request) {
        PolicyCoverage coverage = lifecycle.coverage(Actor.current(), id, on, asOf);
        String query = request.getQueryString();
        return ResponseEntity.ok(PolicyViews.CoverageView.of(coverage,
                request.getRequestURI() + (query == null ? "" : "?" + query)));
    }

    @PostMapping(path = PolicyViews.POLICIES + "/{id}/endorsement-simulations",
            produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<PolicyViews.EndorsementSimulationView> simulatePolicyEndorsement(
            @PathVariable UUID id, @RequestBody EndorsementBody input, HttpServletRequest request) {
        EndorsementSimulation simulation = lifecycle.simulateEndorsement(Actor.current(), id, input.toInput());
        return ResponseEntity.ok(PolicyViews.EndorsementSimulationView.of(simulation, Languages.resolve(request)));
    }

    @PostMapping(path = PolicyViews.POLICIES + "/{id}/endorsements", produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<PolicyViews.PolicyView> endorsePolicy(
            @PathVariable UUID id, @RequestBody EndorsementBody input, HttpServletRequest request) {
        Actor actor = Actor.current();
        Policy policy = lifecycle.endorse(actor, id, ifMatch(request, id), input.toInput());
        return managed(actor, policy, request);
    }

    @PostMapping(path = PolicyViews.POLICIES + "/{id}/renewal-simulations", produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<PolicyViews.RenewalSimulationView> simulatePolicyRenewal(
            @PathVariable UUID id, @RequestBody RenewalBody input, HttpServletRequest request) {
        RenewalSimulation simulation = renewals.simulate(Actor.current(), id, input.toInput());
        return ResponseEntity.ok(PolicyViews.RenewalSimulationView.of(simulation, Languages.resolve(request)));
    }

    @PostMapping(path = PolicyViews.POLICIES + "/{id}/renewals", produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<PolicyViews.RenewalView> preparePolicyRenewal(
            @PathVariable UUID id, @RequestBody RenewalBody input, HttpServletRequest request) {
        Actor actor = Actor.current();
        PolicyRenewal renewal = renewals.prepare(actor, id, ifMatch(request, id), input.toInput());
        Policy policy = service.find(actor, id);
        return ResponseEntity.ok()
                .eTag(EntityTags.of(policy.version()))
                .body(renewalView(policy, renewal, Languages.resolve(request)));
    }

    @GetMapping(path = PolicyViews.POLICIES + "/{id}/renewal", produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<PolicyViews.RenewalView> getPolicyRenewal(@PathVariable UUID id, HttpServletRequest request) {
        Actor actor = Actor.current();
        Policy policy = service.find(actor, id);
        PolicyRenewal renewal = renewals.current(actor, id).orElseThrow(() -> new BusinessException(
                ErrorCode.RESOURCE_NOT_FOUND, LocalizedMessage.of(
                        "Aucune proposition de renouvellement pour le contrat " + policy.number() + ".",
                        "No renewal proposal for policy " + policy.number() + ".")));
        return ResponseEntity.ok(renewalView(policy, renewal, Languages.resolve(request)));
    }

    @PostMapping(path = PolicyViews.POLICIES + "/{id}/non-renewal", produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<PolicyViews.PolicyView> declinePolicyRenewal(
            @PathVariable UUID id, @RequestBody NonRenewalBody input, HttpServletRequest request) {
        Actor actor = Actor.current();
        Policy policy = renewals.decline(actor, id, ifMatch(request, id),
                new NonRenewalInput(reason(NonRenewalReason.class, input.reason()), input.note()));
        return managed(actor, policy, request);
    }

    @GetMapping(path = "/api/v1/renewals", produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<CursorPage<PolicyViews.RenewalCandidateView>> listRenewals(
            @RequestParam(required = false) String cursor,
            @RequestParam(required = false) Integer limit,
            HttpServletRequest request) {
        CursorPage.Request page = CursorPage.Request.of(cursor, limit, DEFAULT_LIMIT, MAX_LIMIT);
        RenewalCandidate.Key after = page.afterAs(RenewalCandidate.Key::parse);
        List<RenewalCandidate> rows = renewals.portfolio(Actor.current(), page.fetchSize(), after);
        CursorPage<RenewalCandidate> candidates = CursorPage.of(rows, page,
                candidate -> RenewalCandidate.Key.of(candidate).encode(), request);
        String language = Languages.resolve(request);
        Map<String, String> names = new HashMap<>();
        LocalDate today = service.today();
        return ResponseEntity.ok(new CursorPage<>(
                candidates.items().stream()
                        .map(candidate -> PolicyViews.RenewalCandidateView.of(candidate,
                                productName(candidate.policy().productCode(), candidate.policy().versionNumber(),
                                        language, names), today))
                        .toList(),
                candidates.nextCursor(),
                candidates._links()));
    }

    @GetMapping(path = "/api/v1/receivables", produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<CursorPage<PolicyViews.ReceivableView>> listReceivables(
            @RequestParam(required = false) String cursor,
            @RequestParam(required = false) Integer limit,
            HttpServletRequest request) {
        CursorPage.Request page = CursorPage.Request.of(cursor, limit, DEFAULT_LIMIT, MAX_LIMIT);
        Receivable.Key after = page.afterAs(Receivable.Key::parse);
        List<Receivable> rows = portfolio.portfolio(Actor.current(), page.fetchSize(), after);
        CursorPage<Receivable> receivables = CursorPage.of(rows, page,
                receivable -> Receivable.Key.of(receivable).encode(), request);
        return ResponseEntity.ok(new CursorPage<>(
                receivables.items().stream().map(PolicyViews.ReceivableView::of).toList(),
                receivables.nextCursor(),
                receivables._links()));
    }

    @PostMapping(path = PolicyViews.POLICIES + "/{id}/cancellation-simulations",
            produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<PolicyViews.CancellationSimulationView> simulatePolicyCancellation(
            @PathVariable UUID id, @RequestBody SimulationInput input) {
        CancellationSimulation simulation = lifecycle.simulateCancellation(Actor.current(), id, input.effectiveOn(),
                reason(CancellationReason.class, input.reason()));
        return ResponseEntity.ok(PolicyViews.CancellationSimulationView.of(simulation));
    }

    @PostMapping(path = PolicyViews.POLICIES + "/{id}/cancellations", produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<PolicyViews.PolicyView> cancelPolicy(
            @PathVariable UUID id, @RequestBody ActionInput input, HttpServletRequest request) {
        Actor actor = Actor.current();
        Policy policy = lifecycle.cancel(actor, id, ifMatch(request, id), input.effectiveOn(),
                reason(CancellationReason.class, input.reason()), input.note());
        return managed(actor, policy, request);
    }

    @PostMapping(path = PolicyViews.POLICIES + "/{id}/suspensions", produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<PolicyViews.PolicyView> suspendPolicy(
            @PathVariable UUID id, @RequestBody ActionInput input, HttpServletRequest request) {
        Actor actor = Actor.current();
        Policy policy = lifecycle.suspend(actor, id, ifMatch(request, id), input.effectiveOn(),
                reason(SuspensionReason.class, input.reason()), input.note());
        return managed(actor, policy, request);
    }

    @PostMapping(path = PolicyViews.POLICIES + "/{id}/reinstatements", produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<PolicyViews.PolicyView> reinstatePolicy(
            @PathVariable UUID id, @RequestBody ReinstatementInput input, HttpServletRequest request) {
        Actor actor = Actor.current();
        Policy policy = lifecycle.reinstate(actor, id, ifMatch(request, id), input.effectiveOn(),
                Boolean.TRUE.equals(input.extendTerm()));
        return managed(actor, policy, request);
    }

    @PostMapping(path = PolicyViews.POLICIES + "/{id}/annulment-simulations",
            produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<PolicyViews.AnnulmentSimulationView> simulatePolicyAnnulment(
            @PathVariable UUID id, @RequestBody AnnulmentInput input) {
        AnnulmentSimulation simulation = lifecycle.simulateAnnulment(Actor.current(), id,
                reason(AnnulmentReason.class, input.reason()));
        return ResponseEntity.ok(PolicyViews.AnnulmentSimulationView.of(simulation));
    }

    @PostMapping(path = PolicyViews.POLICIES + "/{id}/annulments", produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<PolicyViews.PolicyView> annulPolicy(
            @PathVariable UUID id, @RequestBody AnnulmentInput input, HttpServletRequest request) {
        Actor actor = Actor.current();
        Policy policy = lifecycle.annul(actor, id, ifMatch(request, id), reason(AnnulmentReason.class, input.reason()),
                input.note());
        return managed(actor, policy, request);
    }

    @PostMapping(path = PolicyViews.POLICIES + "/{id}/duplicates", produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<PolicyViews.TransactionView> issuePolicyDuplicate(
            @PathVariable UUID id, @RequestBody DuplicateInput input, HttpServletRequest request) {
        PolicyTransaction transaction = lifecycle.duplicate(Actor.current(), id,
                value(DuplicateDocument.class, input.document(), "/document", "Document", "Document"),
                reason(DuplicateReason.class, input.reason()), input.note());
        return ResponseEntity.created(URI.create(PolicyViews.document(id, transaction.documentId())))
                .body(PolicyViews.TransactionView.of(transaction, PolicyEndorsements.NONE, Languages.resolve(request)));
    }

    @GetMapping(path = PolicyViews.POLICIES + "/{id}/commissions", produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<PolicyCommissionViews.PolicyCommissions> getPolicyCommissions(@PathVariable UUID id) {
        List<CommissionLine> lines = service.commissions(Actor.current(), id);
        return ResponseEntity.ok(PolicyCommissionViews.PolicyCommissions.of(id, lines,
                service.intermediaryNames(lines)));
    }

    @GetMapping(path = PolicyViews.POLICIES + "/{id}/invoices/{invoiceId}", produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<PolicyViews.InvoiceView> getPolicyInvoice(
            @PathVariable UUID id, @PathVariable UUID invoiceId, HttpServletRequest request) {
        return invoice(service.invoice(Actor.current(), id, invoiceId), request);
    }

    @PostMapping(path = PolicyViews.POLICIES + "/{id}/invoices/{invoiceId}/refund",
            produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<PolicyViews.InvoiceView> recordInvoiceRefund(
            @PathVariable UUID id, @PathVariable UUID invoiceId, @RequestBody RefundInput input,
            HttpServletRequest request) {
        PolicyInvoice refunded = service.recordInvoiceRefund(Actor.current(), id, invoiceId,
                current -> EntityTags.requireMatch(request, current, PolicyViews.invoice(id, invoiceId)),
                input.method(), input.reference(), input.note());
        return invoice(refunded, request);
    }

    private ResponseEntity<PolicyViews.InvoiceView> invoice(PolicyInvoice invoice, HttpServletRequest request) {
        return ResponseEntity.ok()
                .eTag(EntityTags.of(invoice.invoice().version()))
                .body(PolicyViews.InvoiceView.of(invoice, service.today(), Instant.now(),
                        Languages.resolve(request)));
    }

    private static LongConsumer ifMatch(HttpServletRequest request, UUID id) {
        return current -> EntityTags.requireMatch(request, current, PolicyViews.policy(id));
    }

    private ResponseEntity<PolicyViews.PolicyView> managed(Actor actor, Policy policy, HttpServletRequest request) {
        return ResponseEntity.ok()
                .eTag(EntityTags.of(policy.version()))
                .body(view(actor, policy, Languages.resolve(request)));
    }

    /** Motif lu par son code ; nul s'il est absent, 400 {@code UNKNOWN_VALUE} s'il est inconnu. */
    private static <E extends Enum<E>> E reason(Class<E> type, String code) {
        return value(type, code, "/reason", "Motif", "Reason");
    }

    /** Valeur lue par son code ; nulle si elle est absente, 400 {@code UNKNOWN_VALUE} sur le pointeur si inconnue. */
    private static <E extends Enum<E>> E value(Class<E> type, String code, String pointer, String fr, String en) {
        if (code == null) {
            return null;
        }
        try {
            return Enum.valueOf(type, code);
        } catch (IllegalArgumentException unknown) {
            String known = String.join(", ", Arrays.stream(type.getEnumConstants()).map(Enum::name).toList());
            throw new BusinessException(ErrorCode.VALIDATION_FAILED,
                    LocalizedMessage.of(fr + " inconnu : " + code + ".", "Unknown " + en.toLowerCase(java.util.Locale.ROOT)
                            + ": " + code + "."),
                    List.of(new FieldViolation(pointer, "UNKNOWN_VALUE", LocalizedMessage.of(
                            fr + " inconnu : " + code + " (attendu : " + known + ").",
                            "Unknown " + en.toLowerCase(java.util.Locale.ROOT) + ": " + code + " (expected: " + known
                                    + ")."))),
                    List.of());
        }
    }

    private PolicyViews.PolicyView view(Actor actor, Policy policy, String language) {
        List<Invoice> invoices = service.invoices(actor, policy.id());
        return PolicyViews.PolicyView.of(policy, policy.effectiveStatus(service.today()),
                productName(policy.productCode(), policy.versionNumber(), language, new HashMap<>()),
                invoices, portfolio.followUps(policy, invoices), service.documents(actor, policy.id()),
                lifecycle.allowedActions(actor, policy), renewals.current(actor, policy.id()).orElse(null), language,
                service.today());
    }

    /** Proposition lue avec les libellés des questions de sa version (offre lue seulement s'il y a des changements). */
    private PolicyViews.RenewalView renewalView(Policy policy, PolicyRenewal renewal, String language) {
        return PolicyViews.RenewalView.of(renewal, renewal.changes().isEmpty() ? null
                : offers.reoffer(policy.productCode(), renewal.versionNumber()), language);
    }

    /** Nom du produit dans la langue de la réponse, lu une fois par version ; le code à défaut. */
    private String productName(String code, String version, String language, Map<String, String> names) {
        return names.computeIfAbsent(code + " " + version, ignored -> offers.productName(code, version)
                .map(text -> text.in(language))
                .orElse(code));
    }
}
