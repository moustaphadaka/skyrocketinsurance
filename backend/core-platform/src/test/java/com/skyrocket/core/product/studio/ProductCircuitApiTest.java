package com.skyrocket.core.product.studio;

import static com.skyrocket.core.product.studio.ProductStudioApiTest.PRODUCTS;
import static com.skyrocket.core.product.studio.ProductStudioApiTest.TEST_VERSION;
import static com.skyrocket.core.product.studio.ProductStudioApiTest.as;
import static com.skyrocket.core.product.studio.ProductStudioApiTest.autoTestDefinition;
import static com.skyrocket.core.product.studio.ProductStudioApiTest.newTenant;
import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.hasSize;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import com.skyrocket.core.support.IntegrationTest;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.JwtRequestPostProcessor;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import tools.jackson.databind.node.ObjectNode;

/**
 * Circuit de validation (§4.4) : DT soumet, DJ vise, l'assureur porteur vise, l'Administration publie,
 * suspend, réactive ou retire. Chaque test travaille dans un locataire neuf.
 */
class ProductCircuitApiTest extends IntegrationTest {

    static final LocalDate COMMERCIAL_START = LocalDate.now(ZoneOffset.UTC).plusDays(30);

    @Autowired
    MockMvc mvc;

    UUID tenant;

    @BeforeEach
    void newTenantForTest() {
        tenant = newTenant();
    }

    JwtRequestPostProcessor user(String who) {
        return as(who, tenant);
    }

    /** Utilisateur qui cumule conception et juridique : il ne vise pas ce qu'il a conçu. */
    JwtRequestPostProcessor designerAndLawyer() {
        return jwt().jwt(token -> token.subject("sub-dtdj")
                .claim("preferred_username", "dtdj")
                .claim("tenant_id", tenant.toString())
                .claim("realm_access", Map.of("roles", List.of("PRODUCT_DESIGNER", "LEGAL_REVIEWER"))));
    }

    /** Crée AUTO-TEST-GN et y met une définition complète ; renvoie l'ETag obtenu. */
    String draftReadyToSubmit(boolean thirdPartyCarrier, JwtRequestPostProcessor author) throws Exception {
        mvc.perform(post(PRODUCTS)
                        .contentType(MediaType.APPLICATION_JSON)
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .content("""
                                {"code": "AUTO-TEST-GN", "lineOfBusiness": "AUTOMOBILE", "jurisdiction": "GN",
                                 "currency": "GNF", "name": {"fr": "Auto Test Guinée"}, "thirdPartyCarrier": %s}
                                """.formatted(thirdPartyCarrier))
                        .with(author))
                .andExpect(status().isCreated());
        return updateDefinition(autoTestDefinition(), "\"0\"", author);
    }

    String updateDefinition(ObjectNode definition, String ifMatch, JwtRequestPostProcessor author) throws Exception {
        return mvc.perform(put(TEST_VERSION + "/definition")
                        .contentType(MediaType.APPLICATION_JSON)
                        .header("If-Match", ifMatch)
                        .content(Fixtures.JSON.writeValueAsString(definition))
                        .with(author))
                .andExpect(status().isOk())
                .andReturn()
                .getResponse()
                .getHeader("ETag");
    }

    static MockHttpServletRequestBuilder action(String path, String ifMatch, String body, String key) {
        return post(TEST_VERSION + "/" + path)
                .contentType(MediaType.APPLICATION_JSON)
                .header("If-Match", ifMatch)
                .header("Idempotency-Key", key)
                .content(body);
    }

    ResultActions perform(String path, String ifMatch, String body, JwtRequestPostProcessor who) throws Exception {
        return mvc.perform(action(path, ifMatch, body, UUID.randomUUID().toString()).with(who));
    }

    /** Exécute une transition qui doit réussir ; renvoie le nouvel ETag. */
    String step(String path, String ifMatch, String body, JwtRequestPostProcessor who) throws Exception {
        return perform(path, ifMatch, body, who)
                .andExpect(status().isOk())
                .andReturn()
                .getResponse()
                .getHeader("ETag");
    }

    static String publishBody(LocalDate start) {
        return "{\"commercialStart\": \"" + start + "\"}";
    }

    @Test
    void le_circuit_complet_publie_la_version_au_catalogue_et_journalise_chaque_etape() throws Exception {
        String etag = draftReadyToSubmit(true, user("dt"));
        ObjectNode renamed = autoTestDefinition();
        ((ObjectNode) renamed.get("name")).put("fr", "Auto Test Guinée 2028");
        etag = updateDefinition(renamed, etag, user("dt"));

        String submitted = perform("submit", etag, "{}", user("dt"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("SUBMITTED"))
                .andExpect(jsonPath("$.fingerprint").value(DefinitionFingerprint.of("AUTO-TEST-GN", "1.0", renamed)))
                .andExpect(jsonPath("$._templates.approveLegal").doesNotExist())
                .andReturn().getResponse().getHeader("ETag");

        String legal = perform("legal-review/approve", submitted, "{\"comment\": \"Conforme au Code CIMA.\"}", user("dj"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("LEGALLY_APPROVED"))
                .andExpect(jsonPath("$.approvals.legal.by").value("dj"))
                .andExpect(jsonPath("$.approvals.legal.at").isString())
                .andReturn().getResponse().getHeader("ETag");

        String carrier = perform("carrier-review/approve", legal, "{}", user("porteur"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("CARRIER_APPROVED"))
                .andExpect(jsonPath("$.approvals.carrier.by").value("porteur"))
                .andReturn().getResponse().getHeader("ETag");

        perform("publish", carrier, publishBody(COMMERCIAL_START), user("adm"))
                .andExpect(status().isOk())
                .andExpect(header().string("ETag", "\"6\""))
                .andExpect(jsonPath("$.status").value("PUBLISHED"))
                .andExpect(jsonPath("$.commercialStart").value(COMMERCIAL_START.toString()))
                .andExpect(jsonPath("$.publishedAt").isString())
                .andExpect(jsonPath("$._templates.suspend").exists());

        mvc.perform(get("/api/v1/catalog/products").with(user("agent")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[*].code").value(contains("AUTO-TEST-GN")))
                .andExpect(jsonPath("$.items[0].name").value("Auto Test Guinée 2028"))
                .andExpect(jsonPath("$.items[0].currentVersion.number").value("1.0"));

        mvc.perform(get(TEST_VERSION + "/history").with(user("dt")))
                .andExpect(jsonPath("$.items[*].action").value(contains(
                        "PRODUCT_CREATED",
                        "DEFINITION_UPDATED",
                        "DEFINITION_UPDATED",
                        "VERSION_SUBMIT",
                        "VERSION_APPROVE_LEGAL",
                        "VERSION_APPROVE_CARRIER",
                        "VERSION_PUBLISH")))
                .andExpect(jsonPath("$.items[3].details.from").value("DRAFT"))
                .andExpect(jsonPath("$.items[3].details.to").value("SUBMITTED"))
                .andExpect(jsonPath("$.items[3].details.fingerprint").isString())
                .andExpect(jsonPath("$.items[4].details.comment").value("Conforme au Code CIMA."))
                .andExpect(jsonPath("$.items[6].actorName").value("adm"))
                .andExpect(jsonPath("$.items[6].details.commercialStart").value(COMMERCIAL_START.toString()));

        mvc.perform(get("/api/v1/audit/verification").with(user("adm")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.valid").value(true))
                // 7 faits de l'atelier et 6 de la corbeille : 3 tâches ouvertes puis fermées par les visas et la publication.
                .andExpect(jsonPath("$.entriesChecked").value(13));
    }

    @Test
    void sans_porteur_tiers_l_administration_publie_apres_le_visa_juridique() throws Exception {
        String etag = step("submit", draftReadyToSubmit(false, user("dt")), "{}", user("dt"));
        etag = step("legal-review/approve", etag, "{}", user("dj"));

        perform("carrier-review/approve", etag, "{}", user("porteur"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("INVALID_STATE_TRANSITION"));

        perform("publish", etag, publishBody(COMMERCIAL_START), user("adm"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("PUBLISHED"))
                .andExpect(jsonPath("$.approvals.carrier").doesNotExist());
    }

    @Test
    void des_corrections_demandees_se_font_puis_la_version_se_soumet_de_nouveau() throws Exception {
        String etag = step("submit", draftReadyToSubmit(true, user("dt")), "{}", user("dt"));

        etag = perform("legal-review/request-changes", etag, "{\"comment\": \"Préciser la franchise vol.\"}", user("dj"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("CHANGES_REQUESTED"))
                .andExpect(jsonPath("$._templates.updateDefinition").doesNotExist())
                .andReturn().getResponse().getHeader("ETag");

        ObjectNode corrected = autoTestDefinition();
        ((ObjectNode) Fixtures.coverage(corrected, 3).get("deductibles").get(0)).put("percentage", "15");
        etag = updateDefinition(corrected, etag, user("dt"));

        perform("submit", etag, "{}", user("dt"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("SUBMITTED"))
                .andExpect(jsonPath("$.fingerprint").value(DefinitionFingerprint.of("AUTO-TEST-GN", "1.0", corrected)));

        mvc.perform(get(TEST_VERSION + "/history").with(user("dt")))
                .andExpect(jsonPath("$.items[3].action").value("VERSION_REQUEST_LEGAL_CHANGES"))
                .andExpect(jsonPath("$.items[3].details.comment").value("Préciser la franchise vol."));
    }

    @Test
    void les_corrections_demandees_par_le_porteur_effacent_le_visa_juridique() throws Exception {
        String etag = step("submit", draftReadyToSubmit(true, user("dt")), "{}", user("dt"));
        etag = step("legal-review/approve", etag, "{}", user("dj"));

        perform("carrier-review/request-changes", etag, "{\"comment\": \"Plafond vol trop élevé.\"}", user("porteur"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("CHANGES_REQUESTED"))
                .andExpect(jsonPath("$.approvals.legal").doesNotExist());
    }

    @Test
    void une_demande_de_corrections_sans_commentaire_est_refusee() throws Exception {
        String etag = step("submit", draftReadyToSubmit(true, user("dt")), "{}", user("dt"));

        perform("legal-review/request-changes", etag, "{}", user("dj"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.errors[0].pointer").value("/comment"));
    }

    @Test
    void une_version_rejetee_n_offre_plus_aucune_action() throws Exception {
        String etag = step("submit", draftReadyToSubmit(true, user("dt")), "{}", user("dt"));

        perform("legal-review/reject", etag, "{\"reason\": \"Produit hors stratégie.\"}", user("dj"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("REJECTED"))
                .andExpect(jsonPath("$._templates").isEmpty());

        for (String who : List.of("dt", "dj", "porteur", "adm")) {
            mvc.perform(get(TEST_VERSION).with(user(who))).andExpect(jsonPath("$._templates").isEmpty());
        }
    }

    @Test
    void une_soumission_avec_des_controles_en_echec_est_refusee_avec_les_constats() throws Exception {
        mvc.perform(post(PRODUCTS)
                        .contentType(MediaType.APPLICATION_JSON)
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .content(ProductStudioApiTest.createBody("AUTO-TEST-GN"))
                        .with(user("dt")))
                .andExpect(status().isCreated());

        perform("submit", "\"0\"", "{}", user("dt"))
                .andExpect(status().is(422))
                .andExpect(jsonPath("$.code").value("PRODUCT_CHECKS_FAILED"))
                .andExpect(jsonPath("$.errors[0].pointer").value("/coverages"))
                .andExpect(jsonPath("$.errors[0].code").value("STRUCTURE"))
                .andExpect(jsonPath("$.remediation[0].action").value("getProductVersionChecks"))
                .andExpect(jsonPath("$.remediation[0].href").value(TEST_VERSION + "/checks"));
    }

    @Test
    void un_concepteur_juriste_ne_vise_pas_sa_propre_version() throws Exception {
        String etag = step("submit", draftReadyToSubmit(true, designerAndLawyer()), "{}", designerAndLawyer());

        perform("legal-review/approve", etag, "{}", designerAndLawyer())
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("SEPARATION_OF_DUTIES"));
    }

    @Test
    void le_juriste_ne_publie_pas_et_le_refus_se_lit_en_anglais() throws Exception {
        String etag = step("submit", draftReadyToSubmit(true, user("dt")), "{}", user("dt"));
        etag = step("legal-review/approve", etag, "{}", user("dj"));
        etag = step("carrier-review/approve", etag, "{}", user("porteur"));

        perform("publish", etag, publishBody(COMMERCIAL_START), user("dj"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("ACCESS_DENIED"));

        mvc.perform(action("publish", etag, publishBody(COMMERCIAL_START), UUID.randomUUID().toString())
                        .header("Accept-Language", "en")
                        .with(user("dj")))
                .andExpect(status().isForbidden())
                .andExpect(header().string("Content-Language", "en"))
                .andExpect(jsonPath("$.detail").value(containsString("Required role")));
    }

    @Test
    void une_date_de_commercialisation_passee_est_refusee() throws Exception {
        String etag = step("submit", draftReadyToSubmit(false, user("dt")), "{}", user("dt"));
        etag = step("legal-review/approve", etag, "{}", user("dj"));

        perform("publish", etag, publishBody(LocalDate.now(ZoneOffset.UTC).minusDays(1)), user("adm"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors[0].pointer").value("/commercialStart"));
        perform("publish", etag, "{}", user("adm"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors[0].pointer").value("/commercialStart"))
                .andExpect(jsonPath("$.errors[0].code").value("REQUIRED"));
    }

    @Test
    void un_visa_rejoue_avec_la_meme_cle_donne_la_meme_reponse_et_une_seule_entree() throws Exception {
        String etag = step("submit", draftReadyToSubmit(true, user("dt")), "{}", user("dt"));
        String key = UUID.randomUUID().toString();

        String first = mvc.perform(action("legal-review/approve", etag, "{}", key).with(user("dj")))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        String replay = mvc.perform(action("legal-review/approve", etag, "{}", key).with(user("dj")))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();

        assertThat(replay).isEqualTo(first);
        mvc.perform(get(TEST_VERSION + "/history").with(user("dj")))
                .andExpect(jsonPath("$.items[?(@.action == 'VERSION_APPROVE_LEGAL')]", hasSize(1)));
    }

    @Test
    void deux_visas_simultanes_sur_la_meme_version_donnent_un_seul_succes() throws Exception {
        String etag = step("submit", draftReadyToSubmit(true, user("dt")), "{}", user("dt"));
        CountDownLatch start = new CountDownLatch(1);
        Callable<String> approve = () -> {
            start.await();
            MvcResult result = mvc.perform(
                            action("legal-review/approve", etag, "{}", UUID.randomUUID().toString()).with(user("dj")))
                    .andReturn();
            int status = result.getResponse().getStatus();
            return status == 200
                    ? "200"
                    : status + " " + JsonPath.read(result.getResponse().getContentAsString(), "$.code");
        };
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            List<Future<String>> results = new ArrayList<>(List.of(pool.submit(approve), pool.submit(approve)));
            start.countDown();
            List<String> outcomes = new ArrayList<>();
            for (Future<String> result : results) {
                outcomes.add(result.get());
            }
            // Le perdant a lu avant le commit du gagnant (412) ou après (409, la version est déjà visée).
            assertThat(outcomes).containsOnlyOnce("200");
            assertThat(outcomes).filteredOn(outcome -> !outcome.equals("200"))
                    .singleElement()
                    .isIn("412 PRECONDITION_FAILED", "409 INVALID_STATE_TRANSITION");
        } finally {
            pool.shutdownNow();
        }
        mvc.perform(get(TEST_VERSION + "/history").with(user("dj")))
                .andExpect(jsonPath("$.items[?(@.action == 'VERSION_APPROVE_LEGAL')]", hasSize(1)));
    }

    @Test
    void un_second_visa_lu_apres_le_premier_est_refuse_sans_seconde_entree() throws Exception {
        String etag = step("submit", draftReadyToSubmit(true, user("dt")), "{}", user("dt"));
        perform("legal-review/approve", etag, "{}", user("dj")).andExpect(status().isOk());

        // La version est déjà visée : la politique refuse avant de comparer l'ETag (RFC 9110 §13.2.1).
        perform("legal-review/approve", etag, "{}", user("dj"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("INVALID_STATE_TRANSITION"));
        mvc.perform(get(TEST_VERSION + "/history").with(user("dj")))
                .andExpect(jsonPath("$.items[?(@.action == 'VERSION_APPROVE_LEGAL')]", hasSize(1)));
    }

    @Test
    void suspendre_reactiver_puis_retirer_une_version_publiee() throws Exception {
        String etag = step("submit", draftReadyToSubmit(false, user("dt")), "{}", user("dt"));
        etag = step("legal-review/approve", etag, "{}", user("dj"));
        etag = step("publish", etag, publishBody(COMMERCIAL_START), user("adm"));

        etag = perform("suspend", etag, "{\"reason\": \"Révision du tarif.\"}", user("adm"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("SUSPENDED"))
                .andExpect(jsonPath("$._templates.reactivate").exists())
                .andReturn().getResponse().getHeader("ETag");
        etag = perform("reactivate", etag, "{}", user("adm"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("PUBLISHED"))
                .andReturn().getResponse().getHeader("ETag");
        perform("retire", etag, "{\"reason\": \"Remplacé par la gamme 2029.\"}", user("adm"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("RETIRED"));

        mvc.perform(get("/api/v1/catalog/products").with(user("agent")))
                .andExpect(jsonPath("$.items", hasSize(0)));
        mvc.perform(get(TEST_VERSION + "/history").with(user("adm")))
                .andExpect(jsonPath("$.items[*].action").value(contains(
                        "PRODUCT_CREATED",
                        "DEFINITION_UPDATED",
                        "VERSION_SUBMIT",
                        "VERSION_APPROVE_LEGAL",
                        "VERSION_PUBLISH",
                        "VERSION_SUSPEND",
                        "VERSION_REACTIVATE",
                        "VERSION_RETIRE")))
                .andExpect(jsonPath("$.items[5].details.reason").value("Révision du tarif."))
                .andExpect(jsonPath("$.items[7].details.to").value("RETIRED"));
    }
}
