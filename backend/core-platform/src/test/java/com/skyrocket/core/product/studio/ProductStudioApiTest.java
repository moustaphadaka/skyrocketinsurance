package com.skyrocket.core.product.studio;

import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.everyItem;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.is;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.skyrocket.core.support.IntegrationTest;
import com.skyrocket.core.support.OwnerDatabase;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.JwtRequestPostProcessor;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * API de l'atelier (contrat {@code product-studio.yaml}) : création d'un produit, brouillons, contrôles,
 * actions possibles, historique. Chaque test travaille dans un locataire neuf, où {@code AUTO-PART-GN 0.1}
 * est publiée avec une définition complète.
 */
class ProductStudioApiTest extends IntegrationTest {

    static final String BASE = "/api/v1/product-studio";
    static final String VERSIONS = BASE + "/versions";
    static final String PRODUCTS = BASE + "/products";
    static final String TEST_VERSION = PRODUCTS + "/AUTO-TEST-GN/versions/1.0";
    static final String NEW_AUTO_VERSION = PRODUCTS + "/AUTO-PART-GN/versions/1.0";

    static final Map<String, String> ROLES = Map.of(
            "dt", "PRODUCT_DESIGNER",
            "dj", "LEGAL_REVIEWER",
            "porteur", "RISK_CARRIER",
            "adm", "TENANT_ADMIN",
            "agent", "UNDERWRITER");

    @Autowired
    MockMvc mvc;

    UUID tenant;

    @BeforeEach
    void newTenantWithPublishedAuto() {
        tenant = newTenant();
        seedPublishedAuto(tenant);
    }

    static UUID newTenant() {
        UUID id = UUID.randomUUID();
        String code = "ATL-" + id.toString().substring(0, 8).toUpperCase(Locale.ROOT);
        OwnerDatabase.execute("insert into org.tenant (id, code, name) values ('" + id + "', '" + code + "', 'Atelier')");
        return id;
    }

    static void seedPublishedAuto(UUID tenant) {
        String definition = Fixtures.JSON.writeValueAsString(Fixtures.autoParticulierWithPricing()).replace("'", "''");
        OwnerDatabase.execute(
                """
                insert into product.product (tenant_id, code, line_of_business, jurisdiction, name)
                values ('%s', 'AUTO-PART-GN', 'AUTOMOBILE', 'GN', '{"fr": "Auto Particulier Guinée", "en": "Private Car Guinea"}')
                """.formatted(tenant),
                """
                insert into product.product_version
                    (tenant_id, product_id, number, status, commercial_start, published_at, definition)
                select tenant_id, id, '0.1', 'PUBLISHED', date '2027-09-01', timestamptz '2027-08-20 09:30:00+00', '%s'
                from product.product where tenant_id = '%s' and code = 'AUTO-PART-GN'
                """.formatted(definition, tenant));
    }

    /** Utilisateur de test : {@code dt}, {@code dj}, {@code porteur}, {@code adm} ou {@code agent}. */
    JwtRequestPostProcessor as(String who) {
        return as(who, tenant);
    }

    static JwtRequestPostProcessor as(String who, UUID tenant) {
        return jwt().jwt(token -> token.subject("sub-" + who)
                .claim("preferred_username", who)
                .claim("tenant_id", tenant.toString())
                .claim("realm_access", Map.of("roles", List.of(ROLES.get(who)))));
    }

    static MockHttpServletRequestBuilder postJson(String path, String body) {
        return post(path)
                .contentType(MediaType.APPLICATION_JSON)
                .header("Idempotency-Key", UUID.randomUUID().toString())
                .content(body);
    }

    static String createBody(String code) {
        return """
                {"code": "%s", "lineOfBusiness": "AUTOMOBILE", "jurisdiction": "GN", "currency": "GNF",
                 "name": {"fr": "Auto Test Guinée", "en": "Test Car Guinea"}, "thirdPartyCarrier": true}
                """.formatted(code);
    }

    ResultActions createTestProduct() throws Exception {
        return mvc.perform(postJson(PRODUCTS, createBody("AUTO-TEST-GN")).with(as("dt")));
    }

    ResultActions putDefinition(String path, ObjectNode definition, String ifMatch) throws Exception {
        MockHttpServletRequestBuilder request = put(path + "/definition")
                .contentType(MediaType.APPLICATION_JSON)
                .content(Fixtures.JSON.writeValueAsString(definition))
                .with(as("dt"));
        if (ifMatch != null) {
            request.header("If-Match", ifMatch);
        }
        return mvc.perform(request);
    }

    /** Définition complète, modèle tarifaire et jeux de tests justes compris : tous les contrôles passent. */
    static ObjectNode autoTestDefinition() {
        ObjectNode definition = Fixtures.autoParticulierWithPricing();
        ((ObjectNode) definition.get("name")).put("fr", "Auto Test Guinée").put("en", "Test Car Guinea");
        return definition;
    }

    @Test
    void la_creation_d_un_produit_ouvre_un_brouillon_1_0_et_le_journalise() throws Exception {
        createTestProduct()
                .andExpect(status().isCreated())
                .andExpect(header().string("Location", TEST_VERSION))
                .andExpect(header().string("ETag", "\"0\""))
                .andExpect(jsonPath("$.code").value("AUTO-TEST-GN"))
                .andExpect(jsonPath("$.number").value("1.0"))
                .andExpect(jsonPath("$.status").value("DRAFT"))
                .andExpect(jsonPath("$.currency").value("GNF"))
                .andExpect(jsonPath("$.thirdPartyCarrier").value(true))
                .andExpect(jsonPath("$.definition.name.fr").value("Auto Test Guinée"))
                .andExpect(jsonPath("$.definition.coverages", hasSize(0)))
                .andExpect(jsonPath("$.definition.plans", hasSize(0)))
                .andExpect(jsonPath("$.checksPassed").value(false))
                .andExpect(jsonPath("$.createdBy.name").value("dt"))
                .andExpect(jsonPath("$._links.self.href").value(TEST_VERSION));

        mvc.perform(get(TEST_VERSION + "/history").with(as("dt")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[*].action").value(contains("PRODUCT_CREATED")))
                .andExpect(jsonPath("$.items[0].actorName").value("dt"))
                .andExpect(jsonPath("$.items[0].details.code").value("AUTO-TEST-GN"));
    }

    @Test
    void un_code_deja_pris_est_refuse_dans_le_locataire_mais_pas_dans_un_autre() throws Exception {
        createTestProduct().andExpect(status().isCreated());

        createTestProduct()
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("RESOURCE_ALREADY_EXISTS"));

        UUID other = newTenant();
        mvc.perform(postJson(PRODUCTS, createBody("AUTO-TEST-GN")).with(as("dt", other)))
                .andExpect(status().isCreated());
    }

    @Test
    void une_demande_de_creation_incomplete_est_refusee_avec_des_pointeurs() throws Exception {
        mvc.perform(postJson(PRODUCTS, """
                        {"code": "auto test", "lineOfBusiness": "AUTOMOBILE", "jurisdiction": "GN", "currency": "EURO",
                         "name": {"en": "Test Car Guinea"}}
                        """).with(as("dt")))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.errors[*].pointer").value(contains("/code", "/currency", "/name/fr")));
    }

    @Test
    void seuls_la_conception_et_l_administration_creent_un_produit() throws Exception {
        mvc.perform(postJson(PRODUCTS, createBody("AUTO-TEST-GN")).with(as("dj")))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("ACCESS_DENIED"));
    }

    @Test
    void un_brouillon_vide_se_modifie_mais_ne_se_soumet_pas() throws Exception {
        createTestProduct();

        mvc.perform(get(TEST_VERSION).with(as("dt")))
                .andExpect(status().isOk())
                .andExpect(header().string("ETag", "\"0\""))
                .andExpect(jsonPath("$._templates.updateDefinition.method").value("PUT"))
                .andExpect(jsonPath("$._templates.updateDefinition.target").value(TEST_VERSION + "/definition"))
                .andExpect(jsonPath("$._templates.submit").doesNotExist())
                .andExpect(jsonPath("$._links.checks.href").value(TEST_VERSION + "/checks"))
                .andExpect(jsonPath("$._links.allowedActions.href").value(TEST_VERSION + "/allowed-actions"))
                .andExpect(jsonPath("$._links.history.href").value(TEST_VERSION + "/history"))
                .andExpect(jsonPath("$._links['product-versions'].href").value(VERSIONS + "?product=AUTO-TEST-GN"));

        mvc.perform(get(TEST_VERSION + "/allowed-actions").with(as("dt")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.actions", hasSize(11)))
                .andExpect(jsonPath("$.actions[0].action").value("UPDATE_DEFINITION"))
                .andExpect(jsonPath("$.actions[0].allowed").value(true))
                .andExpect(jsonPath("$.actions[1].action").value("SUBMIT"))
                .andExpect(jsonPath("$.actions[1].allowed").value(false))
                .andExpect(jsonPath("$.actions[1].reason").value("PRODUCT_CHECKS_FAILED"))
                .andExpect(jsonPath("$.actions[1].explanation").value(containsString("contrôles")));

        mvc.perform(get(TEST_VERSION + "/allowed-actions").header("Accept-Language", "en").with(as("dt")))
                .andExpect(header().string("Content-Language", "en"))
                .andExpect(jsonPath("$.actions[1].explanation").value(containsString("checks")));

        mvc.perform(get(TEST_VERSION + "/checks").with(as("dt")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.passed").value(false))
                .andExpect(jsonPath("$.checks[0].code").value("STRUCTURE"))
                .andExpect(jsonPath("$.checks[0].status").value("FAILED"))
                .andExpect(jsonPath("$.checks[0].findings[0].pointer").value("/coverages"));
    }

    @Test
    void la_definition_complete_passe_les_controles_et_ouvre_la_soumission() throws Exception {
        createTestProduct();

        putDefinition(TEST_VERSION, autoTestDefinition(), "\"0\"")
                .andExpect(status().isOk())
                .andExpect(header().string("ETag", "\"1\""))
                .andExpect(jsonPath("$.checksPassed").value(true))
                .andExpect(jsonPath("$.definition.plans[*].code").value(contains("TIERS", "TIERS_PLUS", "TOUS_RISQUES")))
                .andExpect(jsonPath("$.fingerprint").value(DefinitionFingerprint.of(
                        "AUTO-TEST-GN", "1.0", autoTestDefinition())))
                .andExpect(jsonPath("$._templates.submit.method").value("POST"))
                .andExpect(jsonPath("$._templates.submit.target").value(TEST_VERSION + "/submit"));

        mvc.perform(get(TEST_VERSION + "/checks").with(as("dt")))
                .andExpect(jsonPath("$.passed").value(true))
                .andExpect(jsonPath("$.checks[*].code").value(contains(
                        "STRUCTURE", "COVERAGE_ATTRIBUTES", "MOTOR_LIABILITY", "AMOUNTS", "TRANSLATIONS",
                        "REGULATORY_FLOOR", "TAXES_AND_FEES", "QUESTIONNAIRE", "COMMISSIONS", "PRICING", "TESTS")))
                .andExpect(jsonPath("$.checks[*].status", everyItem(is("PASSED"))));
    }

    @Test
    void un_questionnaire_s_enregistre_et_se_controle() throws Exception {
        createTestProduct();
        ObjectNode definition = Fixtures.withQuestionnaire(autoTestDefinition());

        putDefinition(TEST_VERSION, definition, "\"0\"")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.checksPassed").value(true))
                .andExpect(jsonPath("$.definition.questionnaire.steps[*].code")
                        .value(contains("BESOIN", "VEHICULE", "CIRCULATION")))
                .andExpect(jsonPath("$.definition.questionnaire.questions[5].showIf[0].values[0]").value(true));

        ((ArrayNode) definition.get("questionnaire").get("questions")).remove(7);
        putDefinition(TEST_VERSION, definition, "\"1\"")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.checksPassed").value(false));
        mvc.perform(get(TEST_VERSION + "/checks").with(as("dt")))
                .andExpect(jsonPath("$.checks[7].code").value("QUESTIONNAIRE"))
                .andExpect(jsonPath("$.checks[7].status").value("FAILED"))
                .andExpect(jsonPath("$.checks[7].findings[0].pointer").value("/pricing/variables/2"));

        Fixtures.question(definition, 0).put("type", "PHOTO");
        putDefinition(TEST_VERSION, definition, "\"2\"")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors[0].pointer").value("/questionnaire/questions/0/type"));
    }

    @Test
    void la_modification_exige_if_match() throws Exception {
        createTestProduct();

        putDefinition(TEST_VERSION, autoTestDefinition(), null)
                .andExpect(status().isPreconditionRequired())
                .andExpect(jsonPath("$.code").value("PRECONDITION_REQUIRED"));
    }

    @Test
    void une_modification_sur_une_version_perimee_recoit_412_et_la_piste_de_relecture() throws Exception {
        createTestProduct();
        putDefinition(TEST_VERSION, autoTestDefinition(), "\"0\"").andExpect(status().isOk());

        putDefinition(TEST_VERSION, autoTestDefinition(), "\"0\"")
                .andExpect(status().isPreconditionFailed())
                .andExpect(jsonPath("$.code").value("PRECONDITION_FAILED"))
                .andExpect(jsonPath("$.remediation[0].action").value("reloadResource"))
                .andExpect(jsonPath("$.remediation[0].href").value(TEST_VERSION));
    }

    @Test
    void une_definition_mal_formee_est_refusee_avec_un_pointeur() throws Exception {
        createTestProduct();
        ObjectNode definition = autoTestDefinition();
        Fixtures.coverage(definition, 0).put("nature", "TELEPORTATION");

        putDefinition(TEST_VERSION, definition, "\"0\"")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.errors[0].pointer").value("/coverages/0/nature"))
                .andExpect(jsonPath("$.errors[0].code").value("UNKNOWN_VALUE"));
    }

    @Test
    void un_montant_decimal_en_gnf_est_enregistre_et_signale_par_le_controle_des_montants() throws Exception {
        createTestProduct();
        ObjectNode definition = autoTestDefinition();
        ((ObjectNode) Fixtures.coverage(definition, 2).get("deductibles").get(0).get("amount")).put("amount", "12.5");

        putDefinition(TEST_VERSION, definition, "\"0\"")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.checksPassed").value(false))
                .andExpect(jsonPath("$._templates.submit").doesNotExist());

        mvc.perform(get(TEST_VERSION + "/checks").with(as("dt")))
                .andExpect(jsonPath("$.checks[3].code").value("AMOUNTS"))
                .andExpect(jsonPath("$.checks[3].status").value("FAILED"))
                .andExpect(jsonPath("$.checks[3].findings[0].pointer").value("/coverages/2/deductibles/0/amount/amount"));
    }

    @Test
    void une_expression_qui_ne_compile_pas_est_enregistree_et_signalee_par_le_controle_pricing() throws Exception {
        createTestProduct();
        ObjectNode definition = autoTestDefinition();
        Fixtures.pricingStep(definition, 0, 1).put("expression", "base *");

        putDefinition(TEST_VERSION, definition, "\"0\"")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.checksPassed").value(false))
                .andExpect(jsonPath("$.definition.pricing.coverages[0].steps[1].expression").value("base *"));

        mvc.perform(get(TEST_VERSION + "/checks").with(as("dt")))
                .andExpect(jsonPath("$.checks[9].code").value("PRICING"))
                .andExpect(jsonPath("$.checks[9].status").value("FAILED"))
                .andExpect(jsonPath("$.checks[9].findings[0].pointer").value("/pricing/coverages/0/steps/1/expression"))
                .andExpect(jsonPath("$.checks[9].findings[0].message").value(containsString("Expression invalide")))
                .andExpect(jsonPath("$.checks[10].code").value("TESTS"))
                .andExpect(jsonPath("$.checks[10].status").value("FAILED"))
                .andExpect(jsonPath("$.checks[10].findings[0].pointer").value("/pricing"));
    }

    @Test
    void une_regle_de_table_inconnue_est_refusee_avec_un_pointeur() throws Exception {
        createTestProduct();
        ObjectNode definition = autoTestDefinition();
        Fixtures.pricingTable(definition, 0).put("hitPolicy", "PRIORITY");

        putDefinition(TEST_VERSION, definition, "\"0\"")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.errors[0].pointer").value("/pricing/tables/0/hitPolicy"))
                .andExpect(jsonPath("$.errors[0].code").value("UNKNOWN_VALUE"));
    }

    @Test
    void un_brouillon_sans_modele_tarifaire_ne_se_soumet_pas() throws Exception {
        createTestProduct();
        ObjectNode definition = autoTestDefinition();
        definition.remove("pricing");
        putDefinition(TEST_VERSION, definition, "\"0\"")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.checksPassed").value(false));

        mvc.perform(postJson(TEST_VERSION + "/submit", "{}").header("If-Match", "\"1\"").with(as("dt")))
                .andExpect(status().is(422))
                .andExpect(jsonPath("$.code").value("PRODUCT_CHECKS_FAILED"))
                .andExpect(jsonPath("$.errors[*].code").value(contains("REGULATORY_FLOOR", "PRICING", "TESTS")))
                .andExpect(jsonPath("$.errors[0].pointer").value("/pricing/coverages"));
    }

    @Test
    void une_rc_sans_tarif_minimum_du_pack_ne_se_soumet_pas() throws Exception {
        createTestProduct();
        ObjectNode definition = autoTestDefinition();
        ((ArrayNode) definition.get("pricing").get("coverages").get(0).get("steps")).remove(4);
        putDefinition(TEST_VERSION, definition, "\"0\"")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.checksPassed").value(false));

        mvc.perform(get(TEST_VERSION + "/checks").with(as("dt")))
                .andExpect(jsonPath("$.checks[5].code").value("REGULATORY_FLOOR"))
                .andExpect(jsonPath("$.checks[5].status").value("FAILED"))
                .andExpect(jsonPath("$.checks[5].findings[0].pointer").value("/pricing/coverages/0/steps"))
                .andExpect(jsonPath("$.checks[6].code").value("TAXES_AND_FEES"))
                .andExpect(jsonPath("$.checks[6].status").value("PASSED"));

        mvc.perform(postJson(TEST_VERSION + "/submit", "{}").header("If-Match", "\"1\"").with(as("dt")))
                .andExpect(status().is(422))
                .andExpect(jsonPath("$.code").value("PRODUCT_CHECKS_FAILED"))
                .andExpect(jsonPath("$.errors[*].code").value(contains("REGULATORY_FLOOR")));
    }

    @Test
    void le_juriste_lit_un_brouillon_sans_aucune_action() throws Exception {
        createTestProduct();

        mvc.perform(get(TEST_VERSION).with(as("dj")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$._templates").isEmpty());
    }

    @Test
    void un_role_hors_atelier_n_a_pas_acces() throws Exception {
        createTestProduct();

        mvc.perform(get(VERSIONS).with(as("agent")))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("ACCESS_DENIED"));
        mvc.perform(get(TEST_VERSION).with(as("agent"))).andExpect(status().isForbidden());
    }

    @Test
    void la_version_d_un_autre_locataire_est_introuvable() throws Exception {
        createTestProduct();

        mvc.perform(get(TEST_VERSION).with(as("dt", newTenant())))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("RESOURCE_NOT_FOUND"));
    }

    @Test
    void la_liste_montre_les_versions_du_locataire_et_leurs_actions() throws Exception {
        createTestProduct();

        mvc.perform(get(VERSIONS).with(as("dt")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[*].code").value(contains("AUTO-PART-GN", "AUTO-TEST-GN")))
                .andExpect(jsonPath("$.items[*].number").value(contains("0.1", "1.0")))
                .andExpect(jsonPath("$.items[0].name").value("Auto Particulier Guinée"))
                .andExpect(jsonPath("$.items[0].status").value("PUBLISHED"))
                .andExpect(jsonPath("$.items[0]._links.self.href").value(PRODUCTS + "/AUTO-PART-GN/versions/0.1"))
                .andExpect(jsonPath("$.items[0]._templates").isEmpty())
                .andExpect(jsonPath("$.items[1]._templates.updateDefinition").exists())
                .andExpect(jsonPath("$._templates.createProduct.method").value("POST"))
                .andExpect(jsonPath("$._templates.createProduct.target").value(PRODUCTS));

        mvc.perform(get(VERSIONS).with(as("adm")))
                .andExpect(jsonPath("$.items[0]._templates.suspend").exists())
                .andExpect(jsonPath("$.items[0]._templates.retire").exists());

        mvc.perform(get(VERSIONS).with(as("dj")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$._templates.createProduct").doesNotExist());

        mvc.perform(get(VERSIONS).param("status", "DRAFT").with(as("dt")))
                .andExpect(jsonPath("$.items[*].code").value(contains("AUTO-TEST-GN")));

        mvc.perform(get(VERSIONS).param("product", "AUTO-PART-GN").with(as("dt")))
                .andExpect(jsonPath("$.items[*].code").value(contains("AUTO-PART-GN")));

        mvc.perform(get(VERSIONS).param("status", "BROUILLON").with(as("dt")))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors[0].pointer").value("/status"));
    }

    @Test
    void la_liste_se_parcourt_par_curseur() throws Exception {
        createTestProduct();

        String next = mvc.perform(get(VERSIONS).param("limit", "1").with(as("dt")))
                .andExpect(jsonPath("$.items[*].code").value(contains("AUTO-PART-GN")))
                .andExpect(jsonPath("$.nextCursor").isString())
                .andReturn()
                .getResponse()
                .getContentAsString();
        String cursor = Fixtures.JSON.readTree(next).get("nextCursor").asString();

        mvc.perform(get(VERSIONS).param("limit", "1").param("cursor", cursor).with(as("dt")))
                .andExpect(jsonPath("$.items[*].code").value(contains("AUTO-TEST-GN")))
                .andExpect(jsonPath("$.nextCursor").doesNotExist());
    }

    @Test
    void une_nouvelle_version_majeure_copie_la_definition_et_reste_unique() throws Exception {
        mvc.perform(postJson(PRODUCTS + "/AUTO-PART-GN/versions", "{\"basedOn\": \"0.1\", \"kind\": \"MAJOR\"}")
                        .with(as("dt")))
                .andExpect(status().isCreated())
                .andExpect(header().string("Location", NEW_AUTO_VERSION))
                .andExpect(header().string("ETag", "\"0\""))
                .andExpect(jsonPath("$.number").value("1.0"))
                .andExpect(jsonPath("$.status").value("DRAFT"))
                .andExpect(jsonPath("$.definition.plans", hasSize(3)))
                .andExpect(jsonPath("$.checksPassed").value(true))
                .andExpect(jsonPath("$.approvals.legal").doesNotExist());

        mvc.perform(postJson(PRODUCTS + "/AUTO-PART-GN/versions", "{\"basedOn\": \"0.1\", \"kind\": \"MINOR\"}")
                        .with(as("dt")))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("OPEN_VERSION_EXISTS"))
                .andExpect(jsonPath("$.remediation[0].href").value(NEW_AUTO_VERSION));
    }

    @Test
    void une_nouvelle_version_mineure_suit_le_plus_grand_numero() throws Exception {
        mvc.perform(postJson(PRODUCTS + "/AUTO-PART-GN/versions", "{\"basedOn\": \"0.1\", \"kind\": \"MINOR\"}")
                        .with(as("adm")))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.number").value("0.2"));
    }

    @Test
    void une_version_de_depart_inconnue_est_refusee() throws Exception {
        mvc.perform(postJson(PRODUCTS + "/AUTO-PART-GN/versions", "{\"basedOn\": \"7.3\", \"kind\": \"MAJOR\"}")
                        .with(as("dt")))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors[0].pointer").value("/basedOn"));
    }

    @Test
    void l_historique_retrace_la_creation_puis_la_modification() throws Exception {
        mvc.perform(postJson(PRODUCTS + "/AUTO-PART-GN/versions", "{\"basedOn\": \"0.1\", \"kind\": \"MAJOR\"}")
                .with(as("dt")));
        ObjectNode definition = Fixtures.autoParticulierWithPricing();
        ((ObjectNode) definition.get("name")).put("en", "Private Car Guinea (2028)");
        putDefinition(NEW_AUTO_VERSION, definition, "\"0\"").andExpect(status().isOk());

        mvc.perform(get(NEW_AUTO_VERSION + "/history").with(as("dj")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[*].action").value(contains("VERSION_CREATED", "DEFINITION_UPDATED")))
                .andExpect(jsonPath("$.items[*].actorName", everyItem(is("dt"))))
                .andExpect(jsonPath("$.items[0].details.basedOn").value("0.1"))
                .andExpect(jsonPath("$.items[*].sequence", hasItem(2)));
    }
}
