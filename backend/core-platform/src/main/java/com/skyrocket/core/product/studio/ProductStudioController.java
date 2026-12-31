package com.skyrocket.core.product.studio;

import com.skyrocket.core.audit.AuditEntry;
import com.skyrocket.core.common.security.Actor;
import com.skyrocket.core.common.web.CursorPage;
import com.skyrocket.core.common.web.EntityTags;
import com.skyrocket.core.common.web.HalFormsTemplate;
import com.skyrocket.core.common.web.HalFormsTemplate.Property;
import com.skyrocket.core.common.web.Languages;
import com.skyrocket.core.common.web.Link;
import com.skyrocket.core.product.studio.StudioRepository.Approval;
import com.skyrocket.core.product.studio.StudioRepository.Position;
import com.skyrocket.core.product.studio.StudioRepository.VersionRow;
import com.skyrocket.core.product.studio.checks.CheckResult;
import com.skyrocket.core.product.studio.definition.DecisionTableWorkbook;
import com.skyrocket.core.product.studio.definition.PricingTestWorkbook;
import com.skyrocket.core.product.studio.lifecycle.ActionTemplates;
import com.skyrocket.core.product.studio.lifecycle.LifecyclePolicy;
import com.skyrocket.core.product.studio.lifecycle.StudioAction;
import com.skyrocket.core.product.studio.lifecycle.VersionStatus;
import com.skyrocket.kernel.error.BusinessException;
import com.skyrocket.kernel.error.ErrorCode;
import com.skyrocket.kernel.error.FieldViolation;
import com.skyrocket.kernel.error.LocalizedMessage;
import jakarta.servlet.http.HttpServletRequest;
import java.net.URI;
import java.util.Arrays;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.JsonNode;

/** Atelier de l'usine à produits (contrat {@code product-studio.yaml}). */
@RestController
class ProductStudioController {

    static final int DEFAULT_LIMIT = 50;
    static final int MAX_LIMIT = 200;

    private static final LocalizedMessage CREATE_PRODUCT = LocalizedMessage.of("Créer un produit", "Create a product");
    private static final List<Property> CREATE_PRODUCT_PROPERTIES = List.of(
            new Property("code", true, "text", 40),
            new Property("lineOfBusiness", true, "text", 40),
            new Property("jurisdiction", true, "text", 2),
            new Property("currency", true, "text", 3),
            new Property("name", true, "object", null),
            new Property("thirdPartyCarrier", false, "checkbox", null));

    private final ProductStudioService studio;

    ProductStudioController(ProductStudioService studio) {
        this.studio = studio;
    }

    @GetMapping(path = StudioLinks.VERSIONS, produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<StudioVersionPage> listProductVersions(
            @RequestParam(required = false) String cursor,
            @RequestParam(required = false) Integer limit,
            @RequestParam(required = false) List<String> status,
            @RequestParam(required = false) String product,
            HttpServletRequest request) {
        Actor actor = Actor.current();
        CursorPage.Request page = CursorPage.Request.of(cursor, limit, DEFAULT_LIMIT, MAX_LIMIT);
        List<StudioSnapshot> rows = studio.versions(actor, page, statuses(status), product);
        CursorPage<StudioSnapshot> fetched = CursorPage.of(rows, page, StudioVersionPage::key, request);

        String language = Languages.resolve(request);
        List<StudioVersionSummary> items = fetched.items().stream()
                .map(snapshot -> summary(snapshot, actor, language))
                .toList();
        Map<String, HalFormsTemplate> templates = new LinkedHashMap<>();
        if (ProductStudioService.canCreate(actor)) {
            templates.put(
                    "createProduct",
                    new HalFormsTemplate("POST", StudioLinks.PRODUCTS, CREATE_PRODUCT.in(language), CREATE_PRODUCT_PROPERTIES));
        }
        return localized(language, new StudioVersionPage(items, fetched.nextCursor(), fetched._links(), templates));
    }

    @PostMapping(
            path = StudioLinks.PRODUCTS,
            consumes = MediaType.APPLICATION_JSON_VALUE,
            produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<StudioVersion> createProduct(@RequestBody CreateProductRequest body, HttpServletRequest request) {
        Actor actor = Actor.current();
        return created(studio.createProduct(actor, body), actor, Languages.resolve(request));
    }

    @PostMapping(
            path = StudioLinks.PRODUCT_VERSIONS,
            consumes = MediaType.APPLICATION_JSON_VALUE,
            produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<StudioVersion> createProductVersion(
            @PathVariable String code, @RequestBody CreateVersionRequest body, HttpServletRequest request) {
        Actor actor = Actor.current();
        return created(studio.createVersion(actor, code, body), actor, Languages.resolve(request));
    }

    @GetMapping(path = StudioLinks.VERSION, produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<StudioVersion> getProductVersion(
            @PathVariable String code, @PathVariable String version, HttpServletRequest request) {
        Actor actor = Actor.current();
        return versionResponse(studio.version(actor, code, version), actor, Languages.resolve(request));
    }

    @PutMapping(
            path = StudioLinks.VERSION + "/definition",
            consumes = MediaType.APPLICATION_JSON_VALUE,
            produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<StudioVersion> updateProductDefinition(
            @PathVariable String code,
            @PathVariable String version,
            @RequestBody JsonNode definition,
            HttpServletRequest request) {
        Actor actor = Actor.current();
        String self = StudioLinks.version(code, version);
        StudioSnapshot updated = studio.updateDefinition(
                actor, code, version, definition, current -> EntityTags.requireMatch(request, current, self));
        return versionResponse(updated, actor, Languages.resolve(request));
    }

    @GetMapping(path = StudioLinks.TABLE, produces = DecisionTableWorkbook.MEDIA_TYPE)
    ResponseEntity<byte[]> exportDecisionTable(
            @PathVariable String code,
            @PathVariable String version,
            @PathVariable String table,
            HttpServletRequest request) {
        String language = Languages.resolve(request);
        byte[] workbook = DecisionTableWorkbook.write(studio.table(Actor.current(), code, version, table), language);
        return ResponseEntity.ok()
                .contentType(MediaType.parseMediaType(DecisionTableWorkbook.MEDIA_TYPE))
                .header(HttpHeaders.CONTENT_LANGUAGE, language)
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment()
                        .filename(code + "-" + version + "-" + table + ".xlsx")
                        .build()
                        .toString())
                .body(workbook);
    }

    @PutMapping(
            path = StudioLinks.TABLE,
            consumes = DecisionTableWorkbook.MEDIA_TYPE,
            produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<StudioVersion> importDecisionTable(
            @PathVariable String code,
            @PathVariable String version,
            @PathVariable String table,
            @RequestBody byte[] workbook,
            HttpServletRequest request) {
        Actor actor = Actor.current();
        String self = StudioLinks.version(code, version);
        StudioSnapshot updated = studio.importTable(
                actor, code, version, table, workbook, current -> EntityTags.requireMatch(request, current, self));
        return versionResponse(updated, actor, Languages.resolve(request));
    }

    @GetMapping(path = StudioLinks.TESTS_WORKBOOK, produces = PricingTestWorkbook.MEDIA_TYPE)
    ResponseEntity<byte[]> exportPricingTests(
            @PathVariable String code, @PathVariable String version, HttpServletRequest request) {
        String language = Languages.resolve(request);
        byte[] workbook = PricingTestWorkbook.write(studio.definitionForTests(Actor.current(), code, version), language);
        return ResponseEntity.ok()
                .contentType(MediaType.parseMediaType(PricingTestWorkbook.MEDIA_TYPE))
                .header(HttpHeaders.CONTENT_LANGUAGE, language)
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment()
                        .filename(code + "-" + version + "-tests.xlsx")
                        .build()
                        .toString())
                .body(workbook);
    }

    @PutMapping(
            path = StudioLinks.TESTS_WORKBOOK,
            consumes = PricingTestWorkbook.MEDIA_TYPE,
            produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<StudioVersion> importPricingTests(
            @PathVariable String code,
            @PathVariable String version,
            @RequestBody byte[] workbook,
            HttpServletRequest request) {
        Actor actor = Actor.current();
        String self = StudioLinks.version(code, version);
        StudioSnapshot updated = studio.importTests(
                actor, code, version, workbook, current -> EntityTags.requireMatch(request, current, self));
        return versionResponse(updated, actor, Languages.resolve(request));
    }

    @GetMapping(path = StudioLinks.VERSION + "/checks", produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<ChecksReport> getProductVersionChecks(
            @PathVariable String code, @PathVariable String version, HttpServletRequest request) {
        StudioSnapshot snapshot = studio.version(Actor.current(), code, version);
        String language = Languages.resolve(request);
        List<ChecksReport.Check> checks = snapshot.checks().stream()
                .map(check -> ChecksReport.Check.of(check, language))
                .toList();
        return localized(language, new ChecksReport(snapshot.checksPassed(), checks));
    }

    @GetMapping(path = StudioLinks.VERSION + "/test-results", produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<TestResults> getProductVersionTestResults(
            @PathVariable String code, @PathVariable String version, HttpServletRequest request) {
        String language = Languages.resolve(request);
        return localized(language, TestResults.of(studio.pricing(Actor.current(), code, version), language));
    }

    @PostMapping(
            path = StudioLinks.VERSION + "/simulations",
            consumes = MediaType.APPLICATION_JSON_VALUE,
            produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<SimulationResult> simulateProductVersionPremium(
            @PathVariable String code,
            @PathVariable String version,
            @RequestBody JsonNode body,
            HttpServletRequest request) {
        String language = Languages.resolve(request);
        return localized(
                language, SimulationResult.of(studio.simulate(Actor.current(), code, version, body), language));
    }

    @GetMapping(path = StudioLinks.VERSION + "/regression", produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<RegressionResult> compareProductVersions(
            @PathVariable String code,
            @PathVariable String version,
            @RequestParam(required = false) String against,
            HttpServletRequest request) {
        String language = Languages.resolve(request);
        return localized(language, RegressionResult.of(studio.regression(Actor.current(), code, version, against), language));
    }

    @GetMapping(path = StudioLinks.VERSION + "/allowed-actions", produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<AllowedActions> getProductVersionAllowedActions(
            @PathVariable String code, @PathVariable String version, HttpServletRequest request) {
        Actor actor = Actor.current();
        StudioSnapshot snapshot = studio.version(actor, code, version);
        String language = Languages.resolve(request);
        List<AllowedAction> actions = LifecyclePolicy.decideAll(snapshot.state(), actor).stream()
                .map(decision -> AllowedAction.of(decision, language))
                .toList();
        return localized(language, new AllowedActions(actions));
    }

    @GetMapping(path = StudioLinks.VERSION + "/history", produces = MediaType.APPLICATION_JSON_VALUE)
    CursorPage<HistoryEntry> listProductVersionHistory(
            @PathVariable String code,
            @PathVariable String version,
            @RequestParam(required = false) String cursor,
            @RequestParam(required = false) Integer limit,
            HttpServletRequest request) {
        CursorPage.Request page = CursorPage.Request.of(cursor, limit, DEFAULT_LIMIT, MAX_LIMIT);
        List<AuditEntry> entries = studio.history(Actor.current(), code, version, page);
        CursorPage<AuditEntry> fetched =
                CursorPage.of(entries, page, entry -> Long.toString(entry.sequence()), request);
        return new CursorPage<>(
                fetched.items().stream().map(HistoryEntry::of).toList(), fetched.nextCursor(), fetched._links());
    }

    @PostMapping(path = StudioLinks.VERSION + "/submit", produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<StudioVersion> submitProductVersion(
            @PathVariable String code,
            @PathVariable String version,
            @RequestBody(required = false) ActionInput body,
            HttpServletRequest request) {
        return transition(code, version, StudioAction.SUBMIT, body, request);
    }

    @PostMapping(path = StudioLinks.VERSION + "/legal-review/request-changes", produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<StudioVersion> requestLegalChanges(
            @PathVariable String code,
            @PathVariable String version,
            @RequestBody(required = false) ActionInput body,
            HttpServletRequest request) {
        return transition(code, version, StudioAction.REQUEST_LEGAL_CHANGES, body, request);
    }

    @PostMapping(path = StudioLinks.VERSION + "/legal-review/approve", produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<StudioVersion> approveLegalReview(
            @PathVariable String code,
            @PathVariable String version,
            @RequestBody(required = false) ActionInput body,
            HttpServletRequest request) {
        return transition(code, version, StudioAction.APPROVE_LEGAL, body, request);
    }

    @PostMapping(path = StudioLinks.VERSION + "/legal-review/reject", produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<StudioVersion> rejectProductVersion(
            @PathVariable String code,
            @PathVariable String version,
            @RequestBody(required = false) ActionInput body,
            HttpServletRequest request) {
        return transition(code, version, StudioAction.REJECT, body, request);
    }

    @PostMapping(path = StudioLinks.VERSION + "/carrier-review/approve", produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<StudioVersion> approveCarrierReview(
            @PathVariable String code,
            @PathVariable String version,
            @RequestBody(required = false) ActionInput body,
            HttpServletRequest request) {
        return transition(code, version, StudioAction.APPROVE_CARRIER, body, request);
    }

    @PostMapping(path = StudioLinks.VERSION + "/carrier-review/request-changes", produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<StudioVersion> requestCarrierChanges(
            @PathVariable String code,
            @PathVariable String version,
            @RequestBody(required = false) ActionInput body,
            HttpServletRequest request) {
        return transition(code, version, StudioAction.REQUEST_CARRIER_CHANGES, body, request);
    }

    @PostMapping(path = StudioLinks.VERSION + "/publish", produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<StudioVersion> publishProductVersion(
            @PathVariable String code,
            @PathVariable String version,
            @RequestBody(required = false) ActionInput body,
            HttpServletRequest request) {
        return transition(code, version, StudioAction.PUBLISH, body, request);
    }

    @PostMapping(path = StudioLinks.VERSION + "/suspend", produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<StudioVersion> suspendProductVersion(
            @PathVariable String code,
            @PathVariable String version,
            @RequestBody(required = false) ActionInput body,
            HttpServletRequest request) {
        return transition(code, version, StudioAction.SUSPEND, body, request);
    }

    @PostMapping(path = StudioLinks.VERSION + "/reactivate", produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<StudioVersion> reactivateProductVersion(
            @PathVariable String code,
            @PathVariable String version,
            @RequestBody(required = false) ActionInput body,
            HttpServletRequest request) {
        return transition(code, version, StudioAction.REACTIVATE, body, request);
    }

    @PostMapping(path = StudioLinks.VERSION + "/retire", produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<StudioVersion> retireProductVersion(
            @PathVariable String code,
            @PathVariable String version,
            @RequestBody(required = false) ActionInput body,
            HttpServletRequest request) {
        return transition(code, version, StudioAction.RETIRE, body, request);
    }

    private ResponseEntity<StudioVersion> transition(
            String code, String version, StudioAction action, ActionInput body, HttpServletRequest request) {
        Actor actor = Actor.current();
        String self = StudioLinks.version(code, version);
        StudioSnapshot moved = studio.transition(
                actor, code, version, action, body, current -> EntityTags.requireMatch(request, current, self));
        return versionResponse(moved, actor, Languages.resolve(request));
    }

    private static Set<VersionStatus> statuses(List<String> values) {
        if (values == null || values.isEmpty()) {
            return Set.of();
        }
        Set<VersionStatus> statuses = EnumSet.noneOf(VersionStatus.class);
        for (String value : values) {
            try {
                statuses.add(VersionStatus.valueOf(value));
            } catch (IllegalArgumentException e) {
                String allowed = String.join(", ", Arrays.stream(VersionStatus.values()).map(Enum::name).toList());
                LocalizedMessage message = LocalizedMessage.of(
                        "Statut inconnu : " + value + " (attendu : " + allowed + ").",
                        "Unknown status: " + value + " (expected: " + allowed + ").");
                throw new BusinessException(
                        ErrorCode.VALIDATION_FAILED,
                        message,
                        List.of(new FieldViolation("/status", "UNKNOWN_VALUE", message)),
                        List.of());
            }
        }
        return statuses;
    }

    private static ResponseEntity<StudioVersion> created(StudioSnapshot snapshot, Actor actor, String language) {
        StudioVersion body = view(snapshot, actor, language);
        return ResponseEntity.created(URI.create(body._links().get("self").href()))
                .eTag(EntityTags.of(snapshot.row().version()))
                .header(HttpHeaders.CONTENT_LANGUAGE, language)
                .body(body);
    }

    private static ResponseEntity<StudioVersion> versionResponse(StudioSnapshot snapshot, Actor actor, String language) {
        return ResponseEntity.ok()
                .eTag(EntityTags.of(snapshot.row().version()))
                .header(HttpHeaders.CONTENT_LANGUAGE, language)
                .body(view(snapshot, actor, language));
    }

    static StudioVersion view(StudioSnapshot snapshot, Actor actor, String language) {
        VersionRow row = snapshot.row();
        String self = StudioLinks.version(row.code(), row.number());
        Map<String, Link> links = new LinkedHashMap<>();
        links.put("self", new Link(self));
        links.put("checks", new Link(self + "/checks"));
        links.put("testResults", new Link(self + "/test-results"));
        links.put("simulations", new Link(self + "/simulations"));
        links.put("allowedActions", new Link(self + "/allowed-actions"));
        links.put("history", new Link(self + "/history"));
        links.put("product-versions", new Link(StudioLinks.productVersions(row.code())));
        return new StudioVersion(
                row.code(),
                row.number(),
                row.status().name(),
                row.lineOfBusiness(),
                row.jurisdiction(),
                row.currency(),
                row.thirdPartyCarrier(),
                snapshot.definition(),
                snapshot.fingerprint(),
                snapshot.checksPassed(),
                new StudioVersion.Person(row.createdByName()),
                new StudioVersion.Approvals(approval(row.legal()), approval(row.carrier())),
                row.commercialStart(),
                row.publishedAt(),
                row.statusChangedAt(),
                links,
                ActionTemplates.forAllowed(
                        LifecyclePolicy.decideAll(snapshot.state(), actor),
                        LifecyclePolicy.decideAllOnBehalf(snapshot.state(), actor),
                        self,
                        language));
    }

    private static StudioVersionSummary summary(StudioSnapshot snapshot, Actor actor, String language) {
        VersionRow row = snapshot.row();
        String self = StudioLinks.version(row.code(), row.number());
        return new StudioVersionSummary(
                row.code(),
                row.number(),
                snapshot.name().in(language),
                row.lineOfBusiness(),
                row.jurisdiction(),
                row.status().name(),
                row.statusChangedAt(),
                Map.of("self", new Link(self)),
                ActionTemplates.forAllowed(
                        LifecyclePolicy.decideAll(snapshot.state(), actor),
                        LifecyclePolicy.decideAllOnBehalf(snapshot.state(), actor),
                        self,
                        language));
    }

    private static StudioVersion.Approval approval(Approval approval) {
        return approval.at() == null ? null : new StudioVersion.Approval(approval.byName(), approval.at());
    }

    private static <T> ResponseEntity<T> localized(String language, T body) {
        return ResponseEntity.ok().header(HttpHeaders.CONTENT_LANGUAGE, language).body(body);
    }

    /** Page de la liste des versions, avec l'action de création au niveau de la page. */
    record StudioVersionPage(
            List<StudioVersionSummary> items,
            String nextCursor,
            Map<String, Link> _links,
            Map<String, HalFormsTemplate> _templates) {

        static String key(StudioSnapshot snapshot) {
            VersionNumber number = VersionNumber.parse(snapshot.row().number());
            return new Position(snapshot.row().code(), number.major(), number.minor()).key();
        }
    }

    /** Résultats des contrôles automatiques, messages dans la langue de la réponse. */
    record ChecksReport(boolean passed, List<Check> checks) {

        record Check(String code, String status, List<FindingView> findings) {

            static Check of(CheckResult result, String language) {
                return new Check(
                        result.code(),
                        result.status().name(),
                        result.findings().stream()
                                .map(finding -> new FindingView(finding.pointer(), finding.message().in(language)))
                                .toList());
            }
        }

        record FindingView(String pointer, String message) {}
    }

    /** Toutes les actions de l'atelier, permises ou non, dans l'ordre du cycle de vie. */
    record AllowedActions(List<AllowedAction> actions) {}

    /** Entrée de l'historique d'une version (journal d'audit). */
    record HistoryEntry(
            long sequence, java.time.Instant occurredAt, String action, String actorName, Map<String, Object> details) {

        static HistoryEntry of(AuditEntry entry) {
            return new HistoryEntry(
                    entry.sequence(),
                    entry.occurredAt(),
                    StudioEvent.apiName(entry.action()),
                    entry.actorName(),
                    entry.details());
        }
    }
}
