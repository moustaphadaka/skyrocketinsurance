package com.skyrocket.core.product.studio;

import static com.skyrocket.core.product.studio.ProductStudioApiTest.PRODUCTS;
import static com.skyrocket.core.product.studio.ProductStudioApiTest.newTenant;
import static com.skyrocket.core.product.studio.ProductStudioApiTest.postJson;
import static com.skyrocket.core.product.studio.ProductStudioApiTest.seedPublishedAuto;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.everyItem;
import static org.hamcrest.Matchers.greaterThanOrEqualTo;
import static org.hamcrest.Matchers.matchesPattern;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.skyrocket.core.support.IntegrationTest;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.JwtRequestPostProcessor;
import org.springframework.test.web.servlet.MockMvc;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * Non-régression entre deux versions d'un produit (contrat {@code product-studio.yaml}) : la version
 * {@code AUTO-PART-GN 0.2}, ouverte depuis la version publiée {@code 0.1}, comparée à celle-ci.
 */
class ProductRegressionApiTest extends IntegrationTest {

    static final String DRAFT = PRODUCTS + "/AUTO-PART-GN/versions/0.2";

    @Autowired
    MockMvc mvc;

    UUID tenant;

    @BeforeEach
    void draftBasedOnPublished() throws Exception {
        tenant = newTenant();
        seedPublishedAuto(tenant);
        mvc.perform(postJson(PRODUCTS + "/AUTO-PART-GN/versions", "{\"basedOn\": \"0.1\", \"kind\": \"MINOR\"}")
                        .with(as("dt")))
                .andExpect(status().isCreated());
    }

    JwtRequestPostProcessor as(String who) {
        return ProductStudioApiTest.as(who, tenant);
    }

    void putDraft(ObjectNode definition) throws Exception {
        mvc.perform(put(DRAFT + "/definition")
                        .contentType(MediaType.APPLICATION_JSON)
                        .header("If-Match", "\"0\"")
                        .content(Fixtures.JSON.writeValueAsString(definition))
                        .with(as("dt")))
                .andExpect(status().isOk());
    }

    @Test
    void une_nouvelle_version_identique_ne_montre_aucun_ecart() throws Exception {
        mvc.perform(get(DRAFT + "/regression").param("against", "0.1").with(as("dt")))
                .andExpect(status().isOk())
                .andExpect(header().string("Content-Language", "fr"))
                .andExpect(jsonPath("$.version").value("0.2"))
                .andExpect(jsonPath("$.against").value("0.1"))
                .andExpect(jsonPath("$.date").exists())
                .andExpect(jsonPath("$.pack.jurisdiction").value("GN"))
                .andExpect(jsonPath("$.summary.cases").value(3))
                .andExpect(jsonPath("$.summary.unchanged").value(3))
                .andExpect(jsonPath("$.summary.largestIncrease").doesNotExist())
                .andExpect(jsonPath("$.cases[0].code").value("TIERS_CONAKRY"))
                .andExpect(jsonPath("$.cases[0].label").value("Tiers, essence, Conakry"))
                .andExpect(jsonPath("$.cases[0].source").value("BOTH"))
                .andExpect(jsonPath("$.cases[0].status").value("UNCHANGED"))
                .andExpect(jsonPath("$.cases[0].version.total").value("135000"))
                .andExpect(jsonPath("$.cases[0].against.coverages.RC").value("120000"))
                .andExpect(jsonPath("$.cases[0].gap.total").value("0"))
                .andExpect(jsonPath("$.cases[0].gap.rate").value("0.0000"))
                .andExpect(jsonPath("$.findings").isEmpty());
    }

    @Test
    void une_hausse_de_table_dans_le_brouillon_apparait_dans_la_comparaison() throws Exception {
        ObjectNode definition = Fixtures.autoParticulierWithPricing();
        ((ObjectNode) Fixtures.pricingTable(definition, 0).get("rows").get(0)).put("result", "110000");
        putDraft(definition);

        mvc.perform(get(DRAFT + "/regression").param("against", "0.1").with(as("dt")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.summary.increased").value(greaterThanOrEqualTo(1)))
                .andExpect(jsonPath("$.summary.largestIncrease").value("0.0889"))
                .andExpect(jsonPath("$.cases[0].status").value("INCREASED"))
                .andExpect(jsonPath("$.cases[0].gap.total").value("12000"))
                .andExpect(jsonPath("$.cases[0].gap.rate").value(matchesPattern("^-?[0-9]+\\.[0-9]{4}$")))
                .andExpect(jsonPath("$.cases[0].version.total").value("147000"))
                .andExpect(jsonPath("$.cases[0].against.total").value("135000"));
    }

    @Test
    void les_messages_suivent_la_langue_demandee() throws Exception {
        ObjectNode definition = Fixtures.autoParticulierWithPricing();
        ((ArrayNode) definition.get("plans")).remove(2);
        ((ArrayNode) definition.get("pricing").get("tests")).remove(2);
        putDraft(definition);

        mvc.perform(get(DRAFT + "/regression").param("against", "0.1").header("Accept-Language", "en").with(as("dt")))
                .andExpect(status().isOk())
                .andExpect(header().string("Content-Language", "en"))
                .andExpect(jsonPath("$.summary.notComparable").value(1))
                .andExpect(jsonPath("$.cases[2].code").value("TOUS_RISQUES"))
                .andExpect(jsonPath("$.cases[2].source").value("AGAINST"))
                .andExpect(jsonPath("$.cases[2].status").value("NOT_COMPARABLE"))
                .andExpect(jsonPath("$.cases[2].version").doesNotExist())
                .andExpect(jsonPath("$.cases[2].gap").doesNotExist())
                .andExpect(jsonPath("$.cases[2].against.total").value("1120000"))
                .andExpect(jsonPath("$.cases[2].findings[0].message", containsString("Version 0.2:")));
    }

    @Test
    void une_version_de_reference_inconnue_donne_404() throws Exception {
        mvc.perform(get(DRAFT + "/regression").param("against", "7.3").with(as("dt")))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("RESOURCE_NOT_FOUND"))
                .andExpect(jsonPath("$.detail", containsString("7.3")));
    }

    @Test
    void sans_against_400() throws Exception {
        mvc.perform(get(DRAFT + "/regression").with(as("dt")))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.errors[*].pointer").value(everyItem(containsString("against"))));
        mvc.perform(get(DRAFT + "/regression").param("against", "").with(as("dt")))
                .andExpect(status().isBadRequest());
    }

    @Test
    void le_juriste_compare_et_un_role_hors_atelier_n_a_pas_acces() throws Exception {
        mvc.perform(get(DRAFT + "/regression").param("against", "0.1").with(as("dj"))).andExpect(status().isOk());
        mvc.perform(get(DRAFT + "/regression").param("against", "0.1").with(as("agent")))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("ACCESS_DENIED"));
    }
}
