package com.skyrocket.core.product.studio;

import static com.skyrocket.core.product.studio.lifecycle.LifecyclePolicy.LEGAL_REVIEWER;
import static com.skyrocket.core.product.studio.lifecycle.LifecyclePolicy.PRODUCT_DESIGNER;
import static com.skyrocket.core.product.studio.lifecycle.LifecyclePolicy.RISK_CARRIER;
import static com.skyrocket.core.product.studio.lifecycle.LifecyclePolicy.TENANT_ADMIN;

import com.skyrocket.core.audit.AuditEntry;
import com.skyrocket.core.audit.AuditRecord;
import com.skyrocket.core.audit.AuditTrail;
import com.skyrocket.core.common.security.Actor;
import com.skyrocket.core.common.tenancy.TenantContext;
import com.skyrocket.core.common.web.CursorPage;
import com.skyrocket.core.org.AdminValidation;
import com.skyrocket.core.org.OnBehalfGrant;
import com.skyrocket.core.org.OnBehalfNotice;
import com.skyrocket.core.product.LocalizedText;
import com.skyrocket.core.product.studio.StudioRepository.Position;
import com.skyrocket.core.product.studio.StudioRepository.VersionRow;
import com.skyrocket.core.product.studio.checks.CheckResult;
import com.skyrocket.core.product.studio.checks.CheckStatus;
import com.skyrocket.core.product.studio.checks.Finding;
import com.skyrocket.core.product.studio.checks.ProductChecks;
import com.skyrocket.core.product.studio.checks.ProductHeader;
import com.skyrocket.core.product.studio.definition.DecisionTable;
import com.skyrocket.core.product.studio.definition.DecisionTableWorkbook;
import com.skyrocket.core.product.studio.definition.PricingTestWorkbook;
import com.skyrocket.core.product.studio.definition.DefinitionReader;
import com.skyrocket.core.product.studio.definition.ProductDefinition;
import com.skyrocket.core.product.studio.definition.TableRow;
import com.skyrocket.core.product.studio.definition.TableSheet;
import com.skyrocket.core.product.studio.lifecycle.Decision;
import com.skyrocket.core.product.studio.lifecycle.LifecyclePolicy;
import com.skyrocket.core.product.studio.lifecycle.OnBehalfDecision;
import com.skyrocket.core.product.studio.lifecycle.StudioAction;
import com.skyrocket.core.product.studio.lifecycle.VersionStatus;
import com.skyrocket.core.product.studio.pricing.CompiledPricing;
import com.skyrocket.core.product.studio.pricing.PricingCache;
import com.skyrocket.core.product.studio.pricing.PricingContext;
import com.skyrocket.core.product.studio.pricing.PricingEngine;
import com.skyrocket.core.product.studio.pricing.PricingFailure;
import com.skyrocket.core.product.studio.pricing.PricingRequest;
import com.skyrocket.core.product.studio.pricing.PricingRegression;
import com.skyrocket.core.product.studio.pricing.PricingResult;
import com.skyrocket.core.product.studio.pricing.RegressionReport;
import com.skyrocket.core.product.studio.pricing.TestReport;
import com.skyrocket.core.referential.JurisdictionPack;
import com.skyrocket.core.referential.JurisdictionPacks;
import com.skyrocket.kernel.error.BusinessException;
import com.skyrocket.kernel.error.ErrorCode;
import com.skyrocket.kernel.error.FieldViolation;
import com.skyrocket.kernel.error.LocalizedMessage;
import com.skyrocket.kernel.error.Remediation;
import com.skyrocket.kernel.money.CurrencyCode;
import java.time.Clock;
import java.time.LocalDate;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.LongConsumer;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * Atelier de l'usine à produits : création des produits et des versions, modification des brouillons,
 * contrôles et historique. Chaque écriture est décidée par {@link LifecyclePolicy} ou réservée aux
 * concepteurs, puis journalisée dans la même transaction.
 */
@Service
class ProductStudioService {

    /** Rôles qui lisent l'atelier. */
    static final String[] READERS = {PRODUCT_DESIGNER, LEGAL_REVIEWER, RISK_CARRIER, TENANT_ADMIN};
    /** Rôles qui créent des produits et des versions (§3.4). */
    static final String[] AUTHORS = {PRODUCT_DESIGNER, TENANT_ADMIN};

    private final StudioRepository repository;
    private final AuditTrail audit;
    private final ObjectMapper json;
    private final PricingCache pricing;
    private final JurisdictionPacks packs;
    private final StudioTasks tasks;
    private final AdminValidation adminValidation;
    private final Clock clock = Clock.systemUTC();

    ProductStudioService(
            StudioRepository repository,
            AuditTrail audit,
            ObjectMapper json,
            PricingCache pricing,
            JurisdictionPacks packs,
            StudioTasks tasks,
            AdminValidation adminValidation) {
        this.repository = repository;
        this.audit = audit;
        this.json = json;
        this.pricing = pricing;
        this.packs = packs;
        this.tasks = tasks;
        this.adminValidation = adminValidation;
    }

    static boolean canCreate(Actor actor) {
        return actor.has(PRODUCT_DESIGNER) || actor.has(TENANT_ADMIN);
    }

    /** Au plus {@link CursorPage.Request#fetchSize()} versions, pour {@link CursorPage#of}. */
    @Transactional(readOnly = true)
    List<StudioSnapshot> versions(
            Actor actor, CursorPage.Request page, Set<VersionStatus> statuses, String product) {
        actor.requireAnyRole(READERS);
        Position after = page.afterAs(Position::parse);
        return repository
                .versions(TenantContext.require(), after == null ? Position.START : after, statuses, product,
                        page.fetchSize())
                .stream()
                .map(this::snapshot)
                .toList();
    }

    @Transactional(readOnly = true)
    StudioSnapshot version(Actor actor, String code, String number) {
        actor.requireAnyRole(READERS);
        return snapshot(find(TenantContext.require(), code, number));
    }

    /** Modèle tarifaire et résultats de ses jeux de tests, à tout statut. */
    @Transactional(readOnly = true)
    VersionPricing pricing(Actor actor, String code, String number) {
        actor.requireAnyRole(READERS);
        return priced(find(TenantContext.require(), code, number));
    }

    /**
     * Non-régression de la version {@code number} contre la version {@code against} du même produit (§4.3) :
     * les deux modèles sont tarifés à la date de référence de la version comparée, avec le pack juridictionnel en
     * vigueur à cette date. 400 sans {@code against}, 404 si l'une des versions n'existe pas.
     */
    @Transactional(readOnly = true)
    RegressionRun regression(Actor actor, String code, String number, String against) {
        actor.requireAnyRole(READERS);
        if (against == null || against.isBlank()) {
            throw new BusinessException(
                    ErrorCode.VALIDATION_FAILED,
                    LocalizedMessage.of(
                            "Indiquez la version de référence (paramètre against).",
                            "Give the reference version (against parameter)."),
                    List.of(new FieldViolation("/query/against", "REQUIRED", LocalizedMessage.of(
                            "Paramètre obligatoire : numéro de la version de référence, par exemple 1.0.",
                            "Required parameter: number of the reference version, for example 1.0."))),
                    List.of());
        }
        UUID tenant = TenantContext.require();
        VersionPricing version = priced(find(tenant, code, number));
        PricingContext context = version.context();
        VersionRow other = find(tenant, code, against.strip());
        VersionPricing reference = priced(other, context(other, context.date()));
        RegressionReport report = PricingRegression.compare(
                new PricingRegression.Side(number, version.evaluation().compiled(), version.definition(), context),
                new PricingRegression.Side(other.number(), reference.evaluation().compiled(), reference.definition(),
                        reference.context()));
        return new RegressionRun(version, reference, context.date(), context.pack(), report);
    }

    /** Versions comparées, date de référence commune, pack en vigueur à cette date (nul sans pack) et écarts. */
    record RegressionRun(
            VersionPricing version,
            VersionPricing against,
            LocalDate date,
            JurisdictionPack pack,
            RegressionReport report) {}

    /**
     * Prime nette d'une formule : 400 si la demande est fausse, 422 {@code PRICING_FAILED} si le modèle ne compile
     * pas ou si le calcul est impossible. Lecture seule : rien n'est enregistré ni journalisé.
     */
    @Transactional(readOnly = true)
    PricingResult simulate(Actor actor, String code, String number, JsonNode body) {
        actor.requireAnyRole(READERS);
        VersionPricing priced = priced(find(TenantContext.require(), code, number));
        PricingRequest request = SimulationRequest.read(body);
        PricingContext context = priced.context();
        PricingCache.Evaluation evaluation = priced.evaluation();
        if (request.date() != null && priced.definition() != null) {
            // Simulation datée : le pack en vigueur à cette date, compilé et mis en cache comme les autres.
            context = context(priced.row(), request.date());
            evaluation = pricing.evaluate(priced.fingerprint(), context, priced.definition());
        }
        return execute(code, number, context, evaluation, priced.definition(), request);
    }

    /**
     * Version vendable (§5.1) : publiée, définition lue. 404 si inconnue, 409 {@code PRODUCT_NOT_SELLABLE} si elle
     * n'est pas publiée, 422 {@code PRICING_FAILED} si sa définition est illisible.
     */
    SaleVersion sellable(String code, String number) {
        return loaded(code, number, SELLABLE);
    }

    /**
     * Version qui se tarifie encore pour les contrats déjà vendus (§5.6, avenant) : publiée, suspendue ou retirée du
     * catalogue. 404 si inconnue, 409 {@code PRODUCT_NOT_SELLABLE} si elle n'a jamais été publiée ou est archivée,
     * 422 {@code PRICING_FAILED} si sa définition est illisible.
     */
    SaleVersion priceable(String code, String number) {
        return loaded(code, number, PRICEABLE);
    }

    /**
     * Version de renouvellement (§5.7) : {@code number} si elle est publiée, sinon la version publiée du produit la
     * plus récemment publiée. 404 si la version est inconnue, 409 {@code PRODUCT_NOT_SELLABLE} si aucune n'est en vente.
     */
    String renewalVersion(String code, String number) {
        UUID tenant = TenantContext.require();
        VersionRow row = find(tenant, code, number);
        if (SELLABLE.contains(row.status())) {
            return row.number();
        }
        return repository.latestPublished(tenant, code).orElseThrow(() -> new BusinessException(
                ErrorCode.PRODUCT_NOT_SELLABLE,
                LocalizedMessage.of(
                        "Aucune version du produit " + code + " n'est en vente : le contrat ne se renouvelle pas.",
                        "No version of product " + code + " is for sale: the policy cannot be renewed.")));
    }

    private static final Set<VersionStatus> SELLABLE = EnumSet.of(VersionStatus.PUBLISHED);
    private static final Set<VersionStatus> PRICEABLE =
            EnumSet.of(VersionStatus.PUBLISHED, VersionStatus.SUSPENDED, VersionStatus.RETIRED);

    private SaleVersion loaded(String code, String number, Set<VersionStatus> allowed) {
        VersionRow row = find(TenantContext.require(), code, number);
        if (!allowed.contains(row.status())) {
            throw new BusinessException(
                    ErrorCode.PRODUCT_NOT_SELLABLE,
                    LocalizedMessage.of(
                            "La version " + number + " du produit " + code + " n'est pas commercialisée (statut "
                                    + row.status() + ").",
                            "Version " + number + " of product " + code + " is not for sale (status " + row.status()
                                    + ")."));
        }
        JsonNode definition = json.readTree(row.definition());
        try {
            return new SaleVersion(
                    row, DefinitionReader.read(definition), DefinitionFingerprint.of(row.code(), row.number(), definition));
        } catch (BusinessException unreadable) {
            throw new BusinessException(
                    ErrorCode.PRICING_FAILED,
                    LocalizedMessage.of(
                            "La définition de la version " + number + " du produit " + code + " est illisible.",
                            "The definition of version " + number + " of product " + code + " is unreadable."),
                    unreadable.violations(),
                    List.of());
        }
    }

    /** Tarification de vente : pack en vigueur à la date de la demande, modèle compilé et mis en cache. */
    PricingResult sell(SaleVersion version, PricingRequest request) {
        PricingContext context = context(version.row(), request.date());
        PricingCache.Evaluation evaluation = pricing.evaluate(version.fingerprint(), context, version.definition());
        return execute(version.row().code(), version.row().number(), context, evaluation, version.definition(), request);
    }

    /** Version du locataire courant, quel que soit son statut. */
    Optional<VersionRow> versionRow(String code, String number) {
        return repository.version(TenantContext.require(), code, number);
    }

    /** Version publiée, sa définition lue et son empreinte. */
    record SaleVersion(VersionRow row, ProductDefinition definition, String fingerprint) {}

    /** Exécute le modèle compilé : 422 {@code PRICING_FAILED} s'il ne s'exécute pas ou si le calcul échoue. */
    private PricingResult execute(
            String code,
            String number,
            PricingContext context,
            PricingCache.Evaluation evaluation,
            ProductDefinition definition,
            PricingRequest request) {
        CompiledPricing compiled = evaluation.compiled();
        if (!compiled.executable()) {
            throw new BusinessException(
                    ErrorCode.PRICING_FAILED,
                    LocalizedMessage.of(
                            "Le modèle tarifaire de la version " + number + " ne s'exécute pas : corrigez les constats"
                                    + " du contrôle PRICING.",
                            "The pricing model of version " + number + " cannot run: fix the PRICING check"
                                    + " findings."),
                    compiled.findings().stream()
                            .map(finding -> new FieldViolation(finding.pointer(), "PRICING", finding.message()))
                            .toList(),
                    List.of(new Remediation(
                            "getProductVersionChecks",
                            LocalizedMessage.of("Lire les contrôles en échec.", "Read the failing checks."),
                            "GET",
                            StudioLinks.version(code, number) + "/checks")));
        }
        try {
            return PricingEngine.price(compiled, definition, context, request);
        } catch (PricingFailure failure) {
            throw new BusinessException(
                    ErrorCode.PRICING_FAILED,
                    failure.message(),
                    List.of(new FieldViolation(failure.pointer(), "CALCULATION", failure.message())),
                    List.of());
        }
    }

    @Transactional(readOnly = true)
    List<AuditEntry> history(Actor actor, String code, String number, CursorPage.Request page) {
        actor.requireAnyRole(READERS);
        VersionRow row = find(TenantContext.require(), code, number);
        return audit.entriesFor(StudioEvent.OBJECT_TYPE, row.id(), page);
    }

    @Transactional
    StudioSnapshot createProduct(Actor actor, CreateProductRequest request) {
        actor.requireAnyRole(AUTHORS);
        requireValid(request.violations());
        UUID tenant = TenantContext.require();
        LocalizedText name = request.localizedName();
        UUID productId;
        try {
            productId = repository.insertProduct(
                    tenant,
                    new StudioRepository.NewProduct(
                            request.code(),
                            request.lineOfBusiness(),
                            request.jurisdiction(),
                            CurrencyCode.valueOf(request.currency()),
                            json.writeValueAsString(name),
                            request.carriedByThirdParty()));
        } catch (DuplicateKeyException e) {
            throw new BusinessException(
                    ErrorCode.RESOURCE_ALREADY_EXISTS,
                    LocalizedMessage.of(
                            "Le code produit " + request.code() + " est déjà pris dans votre locataire.",
                            "Product code " + request.code() + " is already taken in your tenant."));
        }
        String definition = json.writeValueAsString(
                DefinitionReader.write(new ProductDefinition(name, null, List.of(), List.of(), null)));
        String number = "1.0";
        UUID versionId = repository.insertDraft(tenant, productId, number, definition, actor.subject(), actor.username());
        Map<String, Object> details = new LinkedHashMap<>();
        details.put("code", request.code());
        details.put("lineOfBusiness", request.lineOfBusiness());
        details.put("jurisdiction", request.jurisdiction());
        details.put("currency", request.currency());
        details.put("thirdPartyCarrier", request.carriedByThirdParty());
        record(StudioEvent.PRODUCT_CREATED, versionId, request.code() + " " + number, actor, details);
        return snapshot(find(tenant, request.code(), number));
    }

    @Transactional
    StudioSnapshot createVersion(Actor actor, String code, CreateVersionRequest request) {
        actor.requireAnyRole(AUTHORS);
        requireValid(request.violations());
        UUID tenant = TenantContext.require();
        UUID productId = repository.productId(tenant, code).orElseThrow(() -> productNotFound(code));
        VersionRow base = repository.version(tenant, code, request.basedOn()).orElseThrow(() -> invalid(new FieldViolation(
                "/basedOn",
                "UNKNOWN_VALUE",
                LocalizedMessage.of(
                        "Le produit " + code + " n'a pas de version " + request.basedOn() + ".",
                        "Product " + code + " has no version " + request.basedOn() + "."))));
        repository.openVersion(tenant, productId).ifPresent(open -> {
            throw openVersionExists(code, open);
        });
        VersionNumber highest = VersionNumber.parse(repository.highestNumber(tenant, productId).orElseThrow());
        String number = (request.versionKind() == CreateVersionRequest.Kind.MAJOR ? highest.nextMajor() : highest.nextMinor())
                .toString();
        UUID versionId;
        try {
            versionId = repository.insertDraft(tenant, productId, number, base.definition(), actor.subject(), actor.username());
        } catch (DuplicateKeyException e) {
            // Création concurrente : l'autre demande a ouvert la version que celle-ci allait ouvrir.
            throw openVersionExists(code, number);
        }
        record(StudioEvent.VERSION_CREATED, versionId, code + " " + number, actor,
                Map.of("basedOn", request.basedOn(), "kind", request.kind()));
        return snapshot(find(tenant, code, number));
    }

    /**
     * Remplace la définition d'un brouillon. La politique décide d'abord ; {@code precondition} vérifie
     * ensuite l'ETag de la requête contre la version lue.
     */
    @Transactional
    StudioSnapshot updateDefinition(
            Actor actor, String code, String number, JsonNode body, LongConsumer precondition) {
        actor.requireAnyRole(READERS);
        UUID tenant = TenantContext.require();
        StudioSnapshot current = snapshot(find(tenant, code, number));
        requireAllowed(LifecyclePolicy.decide(StudioAction.UPDATE_DEFINITION, current.state(), actor));
        precondition.accept(current.row().version());
        return store(tenant, current, actor, body, precondition, Map.of());
    }

    /** Table de décision d'une version, à tout statut (export Excel) ; 404 si la version n'a pas cette table. */
    @Transactional(readOnly = true)
    DecisionTable table(Actor actor, String code, String number, String table) {
        actor.requireAnyRole(READERS);
        ProductDefinition definition = priced(find(TenantContext.require(), code, number)).definition();
        if (definition == null || definition.pricing() == null) {
            throw noTable(code, number, table);
        }
        return definition.pricing().tables().stream()
                .filter(candidate -> candidate.code().equals(table))
                .findFirst()
                .orElseThrow(() -> noTable(code, number, table));
    }

    /**
     * Remplace une table de décision d'un brouillon par celle d'un classeur Excel : entrées et lignes, et, si le
     * classeur a sa feuille des propriétés, politique de résultat et résultat par défaut ; code et libellé restent.
     * Mêmes règles que {@link #updateDefinition} : politique, puis ETag, puis lecture du classeur.
     */
    @Transactional
    StudioSnapshot importTable(
            Actor actor, String code, String number, String table, byte[] workbook, LongConsumer precondition) {
        actor.requireAnyRole(READERS);
        UUID tenant = TenantContext.require();
        StudioSnapshot current = snapshot(find(tenant, code, number));
        requireAllowed(LifecyclePolicy.decide(StudioAction.UPDATE_DEFINITION, current.state(), actor));
        precondition.accept(current.row().version());
        TableSheet sheet = DecisionTableWorkbook.read(workbook);
        ObjectNode definition = (ObjectNode) current.definition().deepCopy();
        ObjectNode target = null;
        for (JsonNode candidate : definition.path("pricing").path("tables")) {
            if (candidate.isObject() && table.equals(candidate.path("code").asString())) {
                target = (ObjectNode) candidate;
            }
        }
        if (target == null) {
            throw noTable(code, number, table);
        }
        if (sheet.code() != null && !sheet.code().equals(table)) {
            throw new BusinessException(
                    ErrorCode.VALIDATION_FAILED,
                    LocalizedMessage.of(
                            "Ce classeur est celui d'une autre table : voir errors.",
                            "This workbook belongs to another table: see errors."),
                    List.of(new FieldViolation("/workbook/1/B1", "OTHER_TABLE", LocalizedMessage.of(
                            "Ce classeur est celui de la table " + sheet.code() + ", pas de " + table + " : exportez "
                                    + table + " pour la modifier.",
                            "This workbook is the one of table " + sheet.code() + ", not " + table + ": export "
                                    + table + " to edit it."))),
                    List.of());
        }
        ArrayNode inputs = target.putArray("inputs");
        sheet.inputs().forEach(inputs::add);
        ArrayNode rows = target.putArray("rows");
        for (TableRow row : sheet.rows()) {
            ObjectNode item = rows.addObject();
            ArrayNode when = item.putArray("when");
            row.when().forEach(when::add);
            item.put("result", row.result().toPlainString());
        }
        if (sheet.hasProperties()) {
            if (sheet.hitPolicy() != null) {
                target.put("hitPolicy", sheet.hitPolicy().name());
            }
            if (sheet.defaultResult() == null) {
                target.remove("default");
            } else {
                target.put("default", sheet.defaultResult().toPlainString());
            }
        }
        return store(tenant, current, actor, definition, precondition, Map.of("table", table, "source", "XLSX"));
    }

    /**
     * Définition d'une version, pour l'export de ses jeux de tests (classeur des devis de référence), à tout
     * statut ; 422 si la définition enregistrée est illisible.
     */
    ProductDefinition definitionForTests(Actor actor, String code, String number) {
        actor.requireAnyRole(READERS);
        ProductDefinition definition = priced(find(TenantContext.require(), code, number)).definition();
        if (definition == null) {
            throw unreadable(code, number);
        }
        return definition;
    }

    /**
     * Remplace les jeux de tests d'un brouillon par les devis de référence d'un classeur Excel (§4.3). Mêmes
     * règles que {@link #updateDefinition} : politique, puis ETag, puis lecture du classeur, qui exige un modèle
     * tarifaire ; journalisé avec la source XLSX et le nombre de jeux de tests.
     */
    @Transactional
    StudioSnapshot importTests(Actor actor, String code, String number, byte[] workbook, LongConsumer precondition) {
        actor.requireAnyRole(READERS);
        UUID tenant = TenantContext.require();
        StudioSnapshot current = snapshot(find(tenant, code, number));
        requireAllowed(LifecyclePolicy.decide(StudioAction.UPDATE_DEFINITION, current.state(), actor));
        precondition.accept(current.row().version());
        ProductDefinition read = priced(current.row()).definition();
        if (read == null) {
            throw unreadable(code, number);
        }
        if (read.pricing() == null || !current.definition().path("pricing").isObject()) {
            throw new BusinessException(
                    ErrorCode.VALIDATION_FAILED,
                    LocalizedMessage.of(
                            "Cette version n'a pas encore de modèle tarifaire : voir errors.",
                            "This version has no pricing model yet: see errors."),
                    List.of(new FieldViolation("/pricing", "REQUIRED", LocalizedMessage.of(
                            "Saisissez d'abord les variables et le calcul du modèle tarifaire, puis importez les"
                                    + " devis de référence.",
                            "Enter the pricing model's variables and calculation first, then import the reference"
                                    + " quotes."))),
                    List.of());
        }
        ArrayNode tests = PricingTestWorkbook.read(workbook, read);
        ObjectNode definition = (ObjectNode) current.definition().deepCopy();
        ((ObjectNode) definition.get("pricing")).set("tests", tests);
        return store(tenant, current, actor, definition, precondition, Map.of("source", "XLSX", "tests", tests.size()));
    }

    private static BusinessException unreadable(String code, String number) {
        return new BusinessException(
                ErrorCode.PRODUCT_CHECKS_FAILED,
                LocalizedMessage.of(
                        "La définition de la version " + number + " du produit " + code + " est illisible : corrigez-la"
                                + " dans l'éditeur.",
                        "The definition of version " + number + " of product " + code + " is unreadable: fix it in"
                                + " the editor."));
    }

    /**
     * Lit, normalise et enregistre la définition d'un brouillon dont l'ETag a été vérifié, puis journalise
     * {@code DEFINITION_UPDATED} (empreinte et {@code details}).
     */
    private StudioSnapshot store(
            UUID tenant,
            StudioSnapshot current,
            Actor actor,
            JsonNode body,
            LongConsumer precondition,
            Map<String, Object> details) {
        String code = current.row().code();
        String number = current.row().number();
        ProductDefinition definition = DefinitionReader.read(body);
        JsonNode normalized = DefinitionReader.write(definition);
        if (!repository.updateDefinition(tenant, current.row().id(), current.row().version(), json.writeValueAsString(normalized))) {
            // Une autre modification est passée entre la lecture et l'écriture : 412 sur la version relue.
            precondition.accept(find(tenant, code, number).version());
        }
        Map<String, Object> journal = new LinkedHashMap<>();
        journal.put("fingerprint", DefinitionFingerprint.of(code, number, normalized));
        journal.putAll(details);
        record(StudioEvent.DEFINITION_UPDATED, current.row().id(), current.row().label(), actor, journal);
        return snapshot(find(tenant, code, number));
    }

    private static BusinessException noTable(String code, String number, String table) {
        return new BusinessException(
                ErrorCode.RESOURCE_NOT_FOUND,
                LocalizedMessage.of(
                        "Aucune table " + table + " dans la version " + number + " du produit " + code + ".",
                        "No table " + table + " in version " + number + " of product " + code + "."));
    }

    /**
     * Fait passer une version à l'étape suivante du circuit. La politique décide d'abord ; puis
     * {@code precondition} vérifie l'ETag, puis le corps est validé ; la mise à jour ne passe que si la
     * version n'a pas changé depuis la lecture (sinon 412). Journalisé dans la même transaction, qui ferme et
     * ouvre aussi les tâches de la corbeille ({@link StudioTasks}).
     *
     * <p>Avec {@code onBehalf} (ADR-0049), un administrateur agit au nom du valideur attendu : son motif et son code
     * sont vérifiés d'abord ; le recours ne lève que le rôle de la transition et la séparation des tâches
     * ({@link LifecyclePolicy#decideOnBehalf}), puis l'ETag est vérifié, et 409 {@code ON_BEHALF_NOT_NEEDED} si
     * l'action normale suffit. Les tâches fermées portent {@code <ISSUE>_ON_BEHALF}, l'audit porte le recours et la
     * file du rôle remplacé est prévenue.
     */
    @Transactional
    StudioSnapshot transition(
            Actor actor, String code, String number, StudioAction action, ActionInput input, LongConsumer precondition) {
        actor.requireAnyRole(READERS);
        ActionInput body = input == null ? ActionInput.EMPTY : input;
        OnBehalfGrant grant = body.onBehalf() == null ? null : adminValidation.authorize(actor, body.onBehalf());
        UUID tenant = TenantContext.require();
        StudioSnapshot current = snapshot(find(tenant, code, number));
        Decision decision = LifecyclePolicy.decide(action, current.state(), actor);
        OnBehalfDecision onBehalf = null;
        if (grant == null) {
            requireAllowed(decision, current);
        } else if (!decision.allowed()) {
            onBehalf = LifecyclePolicy.decideOnBehalf(action, current.state(), actor);
            if (!onBehalf.allowed()) {
                requireAllowed(LifecyclePolicy.onBehalfRefusal(action, current.state(), actor), current);
            }
        }
        precondition.accept(current.row().version());
        if (grant != null) {
            AdminValidation.requireNeeded(decision.allowed());
        }
        requireValid(body.violations(action, LocalDate.now(clock)));

        VersionStatus target = LifecyclePolicy.target(action);
        LocalDate commercialStart = action == StudioAction.PUBLISH ? body.commercialStartDate() : null;
        StudioRepository.Transition change = new StudioRepository.Transition(
                action, target, current.currentFingerprint(), actor.subject(), actor.username(), commercialStart);
        if (!repository.transition(tenant, current.row().id(), current.row().version(), change)) {
            precondition.accept(find(tenant, code, number).version());
        }
        if (action == StudioAction.PUBLISH) {
            repository.renameProductAfter(tenant, current.row().id());
        }
        Map<String, Object> details = new LinkedHashMap<>();
        details.put("from", current.row().status().name());
        details.put("to", target.name());
        details.put("fingerprint", current.currentFingerprint());
        putIfPresent(details, "comment", body.comment(), action);
        putIfPresent(details, "reason", body.reason(), action);
        if (commercialStart != null) {
            details.put("commercialStart", commercialStart.toString());
        }
        if (onBehalf != null) {
            details.putAll(grant.details(onBehalf.onBehalfOf(), onBehalf.fourEyesLifted()));
        }
        record(StudioEvent.of(action), current.row().id(), current.row().label(), actor, details);
        tasks.after(action, current.row(), actor, onBehalf != null);
        if (onBehalf != null) {
            adminValidation.notice(actor, grant, new OnBehalfNotice(onBehalf.onBehalfOf(), noticeAction(action),
                    StudioEvent.OBJECT_TYPE, current.row().id(), current.row().label(), StudioTasks.link(current.row())));
        }
        return snapshot(find(tenant, code, number));
    }

    /** Refus de la politique : constats des contrôles pour une soumission, sinon le code et l'explication. */
    private static void requireAllowed(Decision decision, StudioSnapshot current) {
        if (!decision.allowed()) {
            throw decision.reason() == ErrorCode.PRODUCT_CHECKS_FAILED
                    ? checksFailed(decision, current)
                    : new BusinessException(decision.reason(), decision.explanation());
        }
    }

    /** Action nommée dans l'avis à la file remplacée : « Visa juridique au nom de la Direction juridique : … ». */
    private static LocalizedMessage noticeAction(StudioAction action) {
        return switch (action) {
            case APPROVE_LEGAL -> LocalizedMessage.of("Visa juridique", "Legal approval");
            case REQUEST_LEGAL_CHANGES -> LocalizedMessage.of("Corrections demandées", "Changes requested");
            case REJECT -> LocalizedMessage.of("Rejet", "Rejection");
            case APPROVE_CARRIER -> LocalizedMessage.of("Visa du porteur", "Carrier approval");
            case REQUEST_CARRIER_CHANGES ->
                LocalizedMessage.of("Corrections demandées (porteur)", "Changes requested (carrier)");
            case PUBLISH -> LocalizedMessage.of("Publication", "Publication");
            default -> LocalizedMessage.of(action.templateName(), action.templateName());
        };
    }

    /** Ne journalise que le texte attendu par l'action (commentaire ou motif). */
    private static void putIfPresent(Map<String, Object> details, String field, String value, StudioAction action) {
        boolean expected = switch (action) {
            case REQUEST_LEGAL_CHANGES, REQUEST_CARRIER_CHANGES, APPROVE_LEGAL, APPROVE_CARRIER -> field.equals("comment");
            case REJECT, SUSPEND, RETIRE -> field.equals("reason");
            default -> false;
        };
        if (expected && value != null && !value.isBlank()) {
            details.put(field, value);
        }
    }

    /** Refus de soumission : un champ en cause par constat, et la piste vers les contrôles. */
    private static BusinessException checksFailed(Decision decision, StudioSnapshot current) {
        List<FieldViolation> violations = current.checks().stream()
                .filter(check -> check.status() == CheckStatus.FAILED)
                .flatMap(check -> check.findings().stream()
                        .map(finding -> new FieldViolation(finding.pointer(), check.code(), finding.message())))
                .toList();
        return new BusinessException(
                decision.reason(),
                decision.explanation(),
                violations,
                List.of(new Remediation(
                        "getProductVersionChecks",
                        LocalizedMessage.of("Lire les contrôles en échec.", "Read the failing checks."),
                        "GET",
                        StudioLinks.version(current.row().code(), current.row().number()) + "/checks")));
    }

    private StudioSnapshot snapshot(VersionRow row) {
        VersionPricing priced = priced(row);
        List<CheckResult> checks;
        if (priced.definition() == null) {
            // Version antérieure à l'atelier, sans définition : la structure est en échec.
            checks = List.of(new CheckResult("STRUCTURE", CheckStatus.FAILED, priced.evaluation().compiled().findings()));
        } else {
            checks = ProductChecks.run(
                    new ProductHeader(row.code(), row.lineOfBusiness(), row.jurisdiction(), row.currency()),
                    priced.definition(),
                    priced.context().pack(),
                    priced.context().date(),
                    priced.evaluation().compiled().findings(),
                    priced.evaluation().report().findings());
        }
        return new StudioSnapshot(row, priced.json(), checks, priced.fingerprint());
    }

    /**
     * Contexte de calcul de la version : date de référence (début de commercialisation, sinon aujourd'hui) et
     * pack juridictionnel en vigueur à cette date.
     */
    private PricingContext context(VersionRow row) {
        return context(row, row.commercialStart() != null ? row.commercialStart() : LocalDate.now(clock));
    }

    private PricingContext context(VersionRow row, LocalDate date) {
        return new PricingContext(row.currency(), row.lineOfBusiness(), row.jurisdiction(), date,
                packs.inForce(row.jurisdiction(), date).orElse(null));
    }

    /** Définition lue et son évaluation tarifaire (cache) ; définition nulle, et constats de lecture, si illisible. */
    private VersionPricing priced(VersionRow row) {
        return priced(row, context(row));
    }

    /** Idem, dans un contexte de calcul donné (une autre date de référence). */
    private VersionPricing priced(VersionRow row, PricingContext context) {
        JsonNode definition = json.readTree(row.definition());
        String fingerprint = DefinitionFingerprint.of(row.code(), row.number(), definition);
        try {
            ProductDefinition read = DefinitionReader.read(definition);
            return new VersionPricing(
                    row, definition, fingerprint, context, read, pricing.evaluate(fingerprint, context, read));
        } catch (BusinessException unreadable) {
            List<Finding> findings = unreadable.violations().stream()
                    .map(violation -> new Finding(violation.pointer(), violation.message()))
                    .toList();
            return new VersionPricing(row, definition, fingerprint, context, null, new PricingCache.Evaluation(
                    new CompiledPricing(null, Map.of(), Map.of(), null, null, findings), TestReport.notRunnable()));
        }
    }

    /** Version, contexte de calcul, définition lue (nulle si illisible) et évaluation de son modèle tarifaire. */
    record VersionPricing(
            VersionRow row,
            JsonNode json,
            String fingerprint,
            PricingContext context,
            ProductDefinition definition,
            PricingCache.Evaluation evaluation) {}

    private VersionRow find(UUID tenant, String code, String number) {
        return repository.version(tenant, code, number).orElseThrow(() -> new BusinessException(
                ErrorCode.RESOURCE_NOT_FOUND,
                LocalizedMessage.of(
                        "Aucune version " + number + " du produit " + code + " dans votre atelier.",
                        "No version " + number + " of product " + code + " in your studio.")));
    }

    private void record(StudioEvent event, UUID versionId, String label, Actor actor, Map<String, Object> details) {
        audit.record(new AuditRecord(event.auditAction(), StudioEvent.OBJECT_TYPE, versionId, label, actor, details));
    }

    static void requireAllowed(Decision decision) {
        if (!decision.allowed()) {
            throw new BusinessException(decision.reason(), decision.explanation());
        }
    }

    private static void requireValid(List<FieldViolation> violations) {
        if (!violations.isEmpty()) {
            throw new BusinessException(
                    ErrorCode.VALIDATION_FAILED,
                    LocalizedMessage.of(
                            "La demande est invalide (" + violations.size() + " erreur(s)) : voir errors.",
                            "The request is invalid (" + violations.size() + " error(s)): see errors."),
                    violations,
                    List.of());
        }
    }

    private static BusinessException invalid(FieldViolation violation) {
        return new BusinessException(ErrorCode.VALIDATION_FAILED, violation.message(), List.of(violation), List.of());
    }

    private static BusinessException productNotFound(String code) {
        return new BusinessException(
                ErrorCode.RESOURCE_NOT_FOUND,
                LocalizedMessage.of(
                        "Aucun produit " + code + " dans votre atelier.", "No product " + code + " in your studio."));
    }

    private static BusinessException openVersionExists(String code, String openNumber) {
        return new BusinessException(
                ErrorCode.OPEN_VERSION_EXISTS,
                LocalizedMessage.of(
                        "Le produit " + code + " a déjà une version ouverte (" + openNumber
                                + ") : terminez-la avant d'en créer une autre.",
                        "Product " + code + " already has an open version (" + openNumber
                                + "): finish it before creating another one."),
                List.of(),
                List.of(new Remediation(
                        "openExistingVersion",
                        LocalizedMessage.of("Reprendre la version ouverte.", "Resume the open version."),
                        "GET",
                        StudioLinks.version(code, openNumber))));
    }
}
