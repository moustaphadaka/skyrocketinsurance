package com.skyrocket.core.product.studio;

import static com.skyrocket.core.product.studio.ProductStudioApiTest.PRODUCTS;
import static com.skyrocket.core.product.studio.ProductStudioApiTest.TEST_VERSION;
import static com.skyrocket.core.product.studio.ProductStudioApiTest.autoTestDefinition;
import static com.skyrocket.core.product.studio.ProductStudioApiTest.createBody;
import static com.skyrocket.core.product.studio.ProductStudioApiTest.newTenant;
import static com.skyrocket.core.product.studio.ProductStudioApiTest.postJson;
import static com.skyrocket.core.product.studio.ProductStudioApiTest.seedPublishedAuto;
import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.containsInAnyOrder;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.hasSize;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.skyrocket.core.support.IntegrationTest;
import java.math.BigDecimal;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.JwtRequestPostProcessor;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * Résultats des jeux de tests et simulation de prime (contrat {@code product-studio.yaml}). Chaque test travaille
 * dans un locataire neuf, où {@code AUTO-PART-GN 0.1} est publiée avec son modèle tarifaire.
 */
class ProductPricingApiTest extends IntegrationTest {

    static final String PUBLISHED = PRODUCTS + "/AUTO-PART-GN/versions/0.1";
    static final String TIERS_CONAKRY = """
            {"plan": "TIERS",
             "inputs": {"puissanceFiscale": 7, "energie": "ESSENCE", "zone": "CONAKRY", "valeurVenale": 5000000,
                        "antivol": false}}
            """;

    static final String TIERS_SEMESTRIEL = """
            {"plan": "TIERS", "date": "2026-12-19",
             "inputs": {"puissanceFiscale": 7, "energie": "ESSENCE", "zone": "CONAKRY", "valeurVenale": 5000000,
                        "antivol": false, "remise": 0, "dureeMois": 12, "fractionnement": "SEMESTRIEL"}}
            """;

    @Autowired
    MockMvc mvc;

    UUID tenant;

    @BeforeEach
    void newTenantWithPublishedAuto() {
        tenant = newTenant();
        seedPublishedAuto(tenant);
    }

    JwtRequestPostProcessor as(String who) {
        return ProductStudioApiTest.as(who, tenant);
    }

    /** Brouillon AUTO-TEST-GN 1.0 portant {@code definition} ; ETag "1". */
    void draftWith(ObjectNode definition) throws Exception {
        mvc.perform(postJson(PRODUCTS, createBody("AUTO-TEST-GN")).with(as("dt"))).andExpect(status().isCreated());
        mvc.perform(put(TEST_VERSION + "/definition")
                        .contentType(MediaType.APPLICATION_JSON)
                        .header("If-Match", "\"0\"")
                        .content(Fixtures.JSON.writeValueAsString(definition))
                        .with(as("dt")))
                .andExpect(status().isOk());
    }

    ResultActions simulate(String version, String body, JwtRequestPostProcessor who) throws Exception {
        return mvc.perform(postJson(version + "/simulations", body).with(who));
    }

    ResultActions simulateIn(String language, String version, String body, JwtRequestPostProcessor who)
            throws Exception {
        return mvc.perform(postJson(version + "/simulations", body).header("Accept-Language", language).with(who));
    }

    @Test
    void les_jeux_de_tests_d_un_brouillon_au_modele_juste_sont_au_vert() throws Exception {
        draftWith(autoTestDefinition());

        mvc.perform(get(TEST_VERSION).with(as("dt")))
                .andExpect(jsonPath("$._links.testResults.href").value(TEST_VERSION + "/test-results"))
                .andExpect(jsonPath("$._links.simulations.href").value(TEST_VERSION + "/simulations"));

        mvc.perform(get(TEST_VERSION + "/test-results").with(as("dt")))
                .andExpect(status().isOk())
                .andExpect(header().string("Content-Language", "fr"))
                .andExpect(jsonPath("$.status").value("PASSED"))
                .andExpect(jsonPath("$.findings", hasSize(0)))
                .andExpect(jsonPath("$.uncovered", hasSize(0)))
                .andExpect(jsonPath("$.outcomes[*].code").value(contains("TIERS_CONAKRY", "TIERS_PLUS_VOL", "TOUS_RISQUES")))
                .andExpect(jsonPath("$.outcomes[0].label").value("Tiers, essence, Conakry"))
                .andExpect(jsonPath("$.outcomes[0].passed").value(true))
                .andExpect(jsonPath("$.outcomes[0].expected.coverages.RC").value("120000"))
                .andExpect(jsonPath("$.outcomes[0].actual.coverages.RC").value("120000"))
                .andExpect(jsonPath("$.outcomes[0].expected.total").value("135000"))
                .andExpect(jsonPath("$.outcomes[0].actual.total").value("135000"))
                .andExpect(jsonPath("$.outcomes[0].findings", hasSize(0)));
    }

    @Test
    void une_formule_qui_cite_une_garantie_absente_reste_lisible_et_sa_simulation_echoue_en_422() throws Exception {
        ObjectNode definition = autoTestDefinition();
        Fixtures.planCoverages(definition, 0).addObject().put("coverageCode", "BRIS_DE_GLACE").put("inclusion", "INCLUDED");
        draftWith(definition);

        mvc.perform(get(TEST_VERSION).with(as("dt"))).andExpect(status().isOk());
        mvc.perform(get(TEST_VERSION + "/checks").with(as("dt")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.checks[0].status").value("FAILED"))
                .andExpect(jsonPath("$.checks[10].code").value("TESTS"))
                .andExpect(jsonPath("$.checks[10].status").value("FAILED"));
        mvc.perform(get(TEST_VERSION + "/test-results").with(as("dt")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("FAILED"))
                .andExpect(jsonPath("$.outcomes[0].findings[0].pointer").value("/plans/0/coverages/2/coverageCode"));
        simulate(TEST_VERSION, TIERS_CONAKRY, as("dt"))
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("PRICING_FAILED"))
                .andExpect(jsonPath("$.errors[0].pointer").value("/plans/0/coverages/2/coverageCode"));
    }

    @Test
    void un_test_faux_donne_failed_avec_l_ecart_dans_la_langue_demandee() throws Exception {
        ObjectNode definition = autoTestDefinition();
        ((ObjectNode) definition.get("pricing").get("tests").get(0).get("expected").get("coverages")).put("RC", "125000");
        draftWith(definition);

        mvc.perform(get(TEST_VERSION + "/test-results").header("Accept-Language", "en").with(as("dj")))
                .andExpect(status().isOk())
                .andExpect(header().string("Content-Language", "en"))
                .andExpect(jsonPath("$.status").value("FAILED"))
                .andExpect(jsonPath("$.outcomes[0].passed").value(false))
                .andExpect(jsonPath("$.outcomes[0].actual.coverages.RC").value("120000"))
                .andExpect(jsonPath("$.outcomes[0].findings[0].pointer").value("/pricing/tests/0"))
                .andExpect(jsonPath("$.outcomes[0].findings[0].message").value(containsString("expected 125000, got 120000")))
                .andExpect(jsonPath("$.outcomes[1].passed").value(true));
    }

    @Test
    void une_simulation_donne_les_primes_en_chaines_decimales_et_la_trace() throws Exception {
        simulate(PUBLISHED, TIERS_CONAKRY, as("dt"))
                .andExpect(status().isOk())
                .andExpect(header().string("Content-Language", "fr"))
                .andExpect(jsonPath("$.currency").value("GNF"))
                .andExpect(jsonPath("$.plan").value("TIERS"))
                .andExpect(jsonPath("$.coverages[*].coverage").value(contains("RC", "DEFENSE_RECOURS")))
                .andExpect(jsonPath("$.coverages[0].premium.amount").value("120000"))
                .andExpect(jsonPath("$.coverages[0].premium.currency").value("GNF"))
                .andExpect(jsonPath("$.coverages[0].trace", hasSize(5)))
                .andExpect(jsonPath("$.coverages[0].trace[0].type").value("TABLE"))
                .andExpect(jsonPath("$.coverages[0].trace[0].table").value("RC_BASE"))
                .andExpect(jsonPath("$.coverages[0].trace[0].into").value("base"))
                .andExpect(jsonPath("$.coverages[0].trace[0].value").value("100000"))
                .andExpect(jsonPath("$.coverages[0].trace[0].rows").value(contains(0)))
                .andExpect(jsonPath("$.coverages[0].trace[2].type").value("COEFFICIENTS"))
                .andExpect(jsonPath("$.coverages[0].trace[2].factors").value(contains("ZONE_CONAKRY")))
                .andExpect(jsonPath("$.coverages[0].trace[2].value").value("120000"))
                .andExpect(jsonPath("$.total.amount").value("135000"))
                .andExpect(jsonPath("$.total.currency").value("GNF"));

        simulateIn("en", PUBLISHED, TIERS_CONAKRY, as("dt"))
                .andExpect(status().isOk())
                .andExpect(header().string("Content-Language", "en"))
                .andExpect(jsonPath("$.coverages[0].premium.amount").value("120000"))
                .andExpect(jsonPath("$.total.amount").value("135000"));
    }

    @Test
    void la_simulation_montre_les_regles_declenchees() throws Exception {
        draftWith(Fixtures.withRules(Fixtures.autoParticulierWithPricing()));
        String risky = """
                {"plan": "TIERS",
                 "inputs": {"puissanceFiscale": 45, "energie": "ESSENCE", "zone": "CONAKRY", "valeurVenale": 60000000,
                            "antivol": false}}
                """;

        simulateIn("en", TEST_VERSION, risky, as("dt"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.rules[*].code").value(contains("PUISSANCE_HORS_CIBLE", "SANS_ANTIVOL")))
                .andExpect(jsonPath("$.rules[0].effect").value("EXCLUSION"))
                .andExpect(jsonPath("$.rules[0].message").value("Vehicle above 40 HP: outside the product target."))
                .andExpect(jsonPath("$.rules[0].level").doesNotExist());
        simulate(PUBLISHED, TIERS_CONAKRY, as("dt"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.rules", hasSize(0)));
    }

    @Test
    void des_entrees_fausses_donnent_400_avec_un_pointeur_par_erreur() throws Exception {
        simulate(PUBLISHED, """
                        {"plan": "TIERS",
                         "inputs": {"puissanceFiscale": "sept", "energie": "GPL", "zone": "CONAKRY", "valeurVenale": -1,
                                    "couleur": "rouge"}}
                        """, as("dt"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.errors[*].pointer").value(containsInAnyOrder(
                        "/inputs/puissanceFiscale", "/inputs/energie", "/inputs/valeurVenale", "/inputs/antivol",
                        "/inputs/couleur")));

        simulate(PUBLISHED, "{\"options\": \"VOL\", \"inputs\": [], \"devise\": \"EUR\"}", as("dt"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors[*].pointer").value(containsInAnyOrder(
                        "/plan", "/options", "/inputs", "/devise")));
    }

    @Test
    void une_division_par_zero_donne_422_pricing_failed_sur_l_etape() throws Exception {
        ObjectNode definition = autoTestDefinition();
        Fixtures.pricingStep(definition, 0, 1).put("expression", "base / 0.0");
        draftWith(definition);

        simulateIn("en", TEST_VERSION, TIERS_CONAKRY, as("dt"))
                .andExpect(status().is(422))
                .andExpect(jsonPath("$.code").value("PRICING_FAILED"))
                .andExpect(jsonPath("$.errors[0].pointer").value("/pricing/coverages/0/steps/1"))
                .andExpect(jsonPath("$.errors[0].message").value(containsString("division by zero")));
    }

    @Test
    void sans_modele_la_simulation_echoue_et_les_tests_ne_sont_pas_jouables() throws Exception {
        ObjectNode definition = autoTestDefinition();
        definition.remove("pricing");
        draftWith(definition);

        simulate(TEST_VERSION, TIERS_CONAKRY, as("dt"))
                .andExpect(status().is(422))
                .andExpect(jsonPath("$.code").value("PRICING_FAILED"))
                .andExpect(jsonPath("$.errors[0].pointer").value("/pricing"))
                .andExpect(jsonPath("$.errors[0].code").value("PRICING"))
                .andExpect(jsonPath("$.remediation[0].action").value("getProductVersionChecks"));

        mvc.perform(get(TEST_VERSION + "/test-results").with(as("dt")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("NOT_RUNNABLE"))
                .andExpect(jsonPath("$.outcomes", hasSize(0)))
                .andExpect(jsonPath("$.findings[0].pointer").value("/pricing"));
    }

    @Test
    void le_juriste_simule_une_version_soumise() throws Exception {
        draftWith(autoTestDefinition());
        mvc.perform(postJson(TEST_VERSION + "/submit", "{}").header("If-Match", "\"1\"").with(as("dt")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("SUBMITTED"));

        simulate(TEST_VERSION, TIERS_CONAKRY, as("dj"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total.amount").value("135000"));
    }

    @Test
    void un_role_hors_atelier_n_a_pas_acces() throws Exception {
        simulate(PUBLISHED, TIERS_CONAKRY, as("agent"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("ACCESS_DENIED"));
        mvc.perform(get(PUBLISHED + "/test-results").with(as("agent"))).andExpect(status().isForbidden());
    }

    @Test
    void une_simulation_sans_idempotency_key_est_refusee() throws Exception {
        mvc.perform(post(PUBLISHED + "/simulations")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(TIERS_CONAKRY)
                        .with(as("dt")))
                .andExpect(status().isBadRequest());
    }

    @Test
    void la_version_d_un_autre_locataire_est_introuvable() throws Exception {
        UUID other = newTenant();

        simulate(PUBLISHED, TIERS_CONAKRY, ProductStudioApiTest.as("dt", other))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("RESOURCE_NOT_FOUND"));
        mvc.perform(get(PUBLISHED + "/test-results").with(ProductStudioApiTest.as("dt", other)))
                .andExpect(status().isNotFound());
    }

    static String tiersConakryOn(String date) {
        return TIERS_CONAKRY.replace("{\"plan\": \"TIERS\",", "{\"plan\": \"TIERS\", \"date\": \"" + date + "\",");
    }

    @Test
    void une_simulation_donne_la_quittance_du_pack_en_vigueur() throws Exception {
        simulate(PUBLISHED, TIERS_CONAKRY, as("dt"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total.amount").value("135000"))
                .andExpect(jsonPath("$.pack.jurisdiction").value("GN"))
                .andExpect(jsonPath("$.pack.version").value("2000.1"))
                .andExpect(jsonPath("$.pack.effectiveFrom").value("2000-01-01"))
                .andExpect(jsonPath("$.invoice.netPremium.amount").value("135000"))
                .andExpect(jsonPath("$.invoice.policyFee.amount").value("5000"))
                .andExpect(jsonPath("$.invoice.taxes[*].code").value(contains("TAXE_CONTRATS", "CONTRIBUTION_FGA")))
                .andExpect(jsonPath("$.invoice.taxes[0].rate").value("0.1"))
                .andExpect(jsonPath("$.invoice.taxes[0].base.amount").value("140000"))
                .andExpect(jsonPath("$.invoice.taxes[0].amount.amount").value("14000"))
                .andExpect(jsonPath("$.invoice.taxes[0].amount.currency").value("GNF"))
                .andExpect(jsonPath("$.invoice.taxes[0].label.fr").exists())
                .andExpect(jsonPath("$.invoice.taxes[0].label.en").exists())
                .andExpect(jsonPath("$.invoice.taxes[1].rate").value("0.025"))
                .andExpect(jsonPath("$.invoice.taxes[1].amount.amount").value("3000"))
                .andExpect(jsonPath("$.invoice.rounding.amount").value("0"))
                .andExpect(jsonPath("$.invoice.total.amount").value("157000"))
                .andExpect(jsonPath("$.invoice.total.currency").value("GNF"))
                .andExpect(jsonPath("$.coverages[0].trace[4].type").value("FLOOR"))
                .andExpect(jsonPath("$.coverages[0].trace[4].source").value("JURISDICTION_PACK"))
                .andExpect(jsonPath("$.coverages[0].trace[4].table").value("RC_MIN_AUTO"))
                .andExpect(jsonPath("$.coverages[0].trace[4].rows").value(contains(1)))
                .andExpect(jsonPath("$.coverages[0].trace[3].source").doesNotExist());
    }

    @Test
    void une_simulation_datee_prend_le_pack_en_vigueur_a_cette_date() throws Exception {
        simulate(PUBLISHED, tiersConakryOn("2999-06-01"), as("dt"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.pack.version").value("2999.1"))
                .andExpect(jsonPath("$.invoice.taxes[0].rate").value("0.2"))
                .andExpect(jsonPath("$.invoice.taxes[0].amount.amount").value("28000"));

        simulate(PUBLISHED, tiersConakryOn("1999-12-31"), as("dt"))
                .andExpect(status().is(422))
                .andExpect(jsonPath("$.code").value("PRICING_FAILED"))
                .andExpect(jsonPath("$.errors[*].pointer").value(contains("/pricing/coverages/0/steps/4/source")));
    }

    @Test
    void sans_plancher_du_pack_une_simulation_hors_pack_n_a_ni_quittance_ni_pack() throws Exception {
        ObjectNode definition = autoTestDefinition();
        ((tools.jackson.databind.node.ArrayNode) definition.get("pricing").get("coverages").get(0).get("steps")).remove(4);
        draftWith(definition);

        simulate(TEST_VERSION, tiersConakryOn("1999-12-31"), as("dt"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total.amount").value("135000"))
                .andExpect(jsonPath("$.pack").doesNotExist())
                .andExpect(jsonPath("$.invoice").doesNotExist());
    }

    @Test
    void une_simulation_fractionnee_donne_un_echeancier_qui_somme_la_quittance() throws Exception {
        draftWith(Fixtures.autoParticulierWithTerm());

        String body = simulate(TEST_VERSION, TIERS_SEMESTRIEL, as("dt"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.termMonths").value(12))
                .andExpect(jsonPath("$.schedule", hasSize(2)))
                .andExpect(jsonPath("$.schedule[*].number").value(contains(1, 2)))
                .andExpect(jsonPath("$.schedule[*].dueDate").value(contains("2026-12-19", "2027-06-19")))
                .andExpect(jsonPath("$.schedule[0].policyFee.amount").value("5000"))
                .andExpect(jsonPath("$.schedule[1].policyFee.amount").value("0"))
                .andExpect(jsonPath("$.schedule[1].amount.currency").value("GNF"))
                .andExpect(jsonPath("$.schedule[1].rounding.currency").value("GNF"))
                .andExpect(jsonPath("$.coverages[0].trace[3].type").value("ADJUSTMENT"))
                .andExpect(jsonPath("$.coverages[0].trace[3].coefficient").value("1"))
                .andExpect(jsonPath("$.coverages[0].trace[3].factors").value(contains("remise")))
                .andExpect(jsonPath("$.coverages[0].trace[6].type").value("DURATION"))
                .andExpect(jsonPath("$.coverages[0].trace[6].table").value("COURT_TERME"))
                .andExpect(jsonPath("$.coverages[0].trace[7].type").value("INSTALMENT"))
                .andExpect(jsonPath("$.coverages[0].trace[7].coefficient").value("1.03"))
                .andExpect(jsonPath("$.coverages[0].trace[7].factors").value(contains("SEMESTRIEL")))
                .andExpect(jsonPath("$.coverages[0].trace[0].coefficient").doesNotExist())
                .andExpect(jsonPath("$.coverages[1].trace[1].source").value("PRORATA"))
                .andReturn()
                .getResponse()
                .getContentAsString();

        JsonNode result = Fixtures.JSON.readTree(body);
        BigDecimal sum = BigDecimal.ZERO;
        for (JsonNode instalment : result.get("schedule")) {
            sum = sum.add(new BigDecimal(instalment.get("amount").get("amount").asString()));
        }
        assertThat(sum).isEqualByComparingTo(result.get("invoice").get("total").get("amount").asString());
    }

    @Test
    void une_simulation_sans_fractionnement_a_une_seule_echeance_de_douze_mois() throws Exception {
        simulate(PUBLISHED, TIERS_CONAKRY, as("dt"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.termMonths").value(12))
                .andExpect(jsonPath("$.schedule", hasSize(1)))
                .andExpect(jsonPath("$.schedule[0].amount.amount").value("157000"))
                .andExpect(jsonPath("$.schedule[0].netPremium.amount").value("135000"));
    }

    @Test
    void un_fractionnement_qui_ne_divise_pas_la_duree_donne_400_sur_l_entree() throws Exception {
        draftWith(Fixtures.autoParticulierWithTerm());

        simulate(TEST_VERSION, TIERS_SEMESTRIEL.replace("\"dureeMois\": 12", "\"dureeMois\": 4")
                        .replace("SEMESTRIEL", "TRIMESTRIEL"), as("dt"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.errors[0].pointer").value("/inputs/fractionnement"))
                .andExpect(jsonPath("$.errors[0].code").value("INCOMPATIBLE"));
    }

    @Test
    void une_date_de_simulation_illisible_donne_400() throws Exception {
        simulate(PUBLISHED, tiersConakryOn("2026-13-01"), as("dt"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.errors[0].pointer").value("/date"))
                .andExpect(jsonPath("$.errors[0].code").value("INVALID_FORMAT"));
    }

    @Test
    void les_resultats_de_tests_montrent_la_prime_ttc_et_le_pack() throws Exception {
        mvc.perform(get(PUBLISHED + "/test-results").with(as("dt")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("PASSED"))
                .andExpect(jsonPath("$.pack.version").value("2000.1"))
                .andExpect(jsonPath("$.outcomes[0].expected.invoiceTotal").value("157000"))
                .andExpect(jsonPath("$.outcomes[0].actual.invoiceTotal").value("157000"))
                .andExpect(jsonPath("$.outcomes[1].expected.invoiceTotal").doesNotExist())
                .andExpect(jsonPath("$.outcomes[1].actual.invoiceTotal").value("261300"));
    }

    @Test
    void les_resultats_de_tests_exposent_les_proprietes() throws Exception {
        ObjectNode definition = autoTestDefinition();
        ObjectNode property = ((ObjectNode) definition.get("pricing")).putArray("properties").addObject();
        property.put("code", "PUISSANCE").put("test", "TIERS_CONAKRY").put("variable", "puissanceFiscale");
        property.putObject("label").put("fr", "La prime n'augmente pas").put("en", "The premium does not increase");
        property.putArray("values").add(5).add(8);
        property.put("target", "TOTAL").put("direction", "NON_INCREASING");
        draftWith(definition);

        mvc.perform(get(TEST_VERSION + "/test-results").header("Accept-Language", "en").with(as("dt")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("FAILED"))
                .andExpect(jsonPath("$.outcomes[0].passed").value(true))
                .andExpect(jsonPath("$.properties[0].code").value("PUISSANCE"))
                .andExpect(jsonPath("$.properties[0].label").value("The premium does not increase"))
                .andExpect(jsonPath("$.properties[0].passed").value(false))
                .andExpect(jsonPath("$.properties[0].findings[0].pointer").value("/pricing/properties/0"))
                .andExpect(jsonPath("$.properties[0].findings[0].message").value(containsString("must not increase")));
        mvc.perform(get(TEST_VERSION + "/checks").with(as("dt")))
                .andExpect(jsonPath("$.checks[10].code").value("TESTS"))
                .andExpect(jsonPath("$.checks[10].status").value("FAILED"));
    }
}
