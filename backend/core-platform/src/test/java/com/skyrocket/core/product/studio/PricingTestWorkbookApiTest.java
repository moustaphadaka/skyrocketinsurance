package com.skyrocket.core.product.studio;

import static com.skyrocket.core.product.studio.DecisionTableExcelApiTest.edited;
import static com.skyrocket.core.product.studio.ProductStudioApiTest.PRODUCTS;
import static com.skyrocket.core.product.studio.ProductStudioApiTest.TEST_VERSION;
import static com.skyrocket.core.product.studio.ProductStudioApiTest.autoTestDefinition;
import static com.skyrocket.core.product.studio.ProductStudioApiTest.createBody;
import static com.skyrocket.core.product.studio.ProductStudioApiTest.newTenant;
import static com.skyrocket.core.product.studio.ProductStudioApiTest.postJson;
import static com.skyrocket.core.product.studio.ProductStudioApiTest.seedPublishedAuto;
import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.hasSize;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.skyrocket.core.product.studio.definition.DefinitionReader;
import com.skyrocket.core.product.studio.definition.PricingTestWorkbook;
import com.skyrocket.core.support.IntegrationTest;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.JwtRequestPostProcessor;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import tools.jackson.databind.node.ObjectNode;

/**
 * Devis de référence en Excel (contrat {@code product-studio.yaml}) : la ressource
 * {@code …/pricing/tests/workbook}, exportée à tout statut, importée dans un brouillon sous {@code If-Match}.
 */
class PricingTestWorkbookApiTest extends IntegrationTest {

    static final String XLSX = PricingTestWorkbook.MEDIA_TYPE;
    static final String TESTS = TEST_VERSION + "/pricing/tests/workbook";

    @Autowired
    MockMvc mvc;

    UUID tenant;

    @BeforeEach
    void draftAutoTest() throws Exception {
        tenant = newTenant();
        seedPublishedAuto(tenant);
        mvc.perform(postJson(PRODUCTS, createBody("AUTO-TEST-GN")).with(as("dt"))).andExpect(status().isCreated());
        define(autoTestDefinition(), "\"0\"");
    }

    void define(ObjectNode definition, String ifMatch) throws Exception {
        mvc.perform(put(TEST_VERSION + "/definition")
                        .contentType(MediaType.APPLICATION_JSON)
                        .header("If-Match", ifMatch)
                        .content(Fixtures.JSON.writeValueAsString(definition))
                        .with(as("dt")))
                .andExpect(status().isOk());
    }

    JwtRequestPostProcessor as(String who) {
        return ProductStudioApiTest.as(who, tenant);
    }

    byte[] export(String path, String who) throws Exception {
        return mvc.perform(get(path).accept(XLSX).with(as(who)))
                .andExpect(status().isOk())
                .andReturn()
                .getResponse()
                .getContentAsByteArray();
    }

    ResultActions importAs(String path, byte[] workbook, String ifMatch, String who) throws Exception {
        var request = put(path).contentType(XLSX).content(workbook).with(as(who));
        if (ifMatch != null) {
            request.header("If-Match", ifMatch);
        }
        return mvc.perform(request);
    }

    @Test
    void exporter_les_jeux_de_tests_rend_un_classeur() throws Exception {
        byte[] workbook = mvc.perform(get(TESTS).accept(XLSX).with(as("dt")).header("Accept-Language", "en"))
                .andExpect(status().isOk())
                .andExpect(header().string("Content-Type", XLSX))
                .andExpect(header().string("Content-Language", "en"))
                .andExpect(header().string("Content-Disposition", containsString("AUTO-TEST-GN-1.0-tests.xlsx")))
                .andReturn()
                .getResponse()
                .getContentAsByteArray();

        var definition = DefinitionReader.read(autoTestDefinition());
        assertThat(PricingTestWorkbook.read(workbook, definition)).hasSize(3);
        assertThat(PricingTestWorkbook.read(export(TESTS, "dj"), definition)).hasSize(3);
    }

    @Test
    void importer_remplace_les_jeux_de_tests_et_journalise() throws Exception {
        byte[] workbook = edited(export(TESTS, "dt"), 1, 0, "TIERS_CONAKRY_BIS");

        importAs(TESTS, workbook, "\"1\"", "dt")
                .andExpect(status().isOk())
                .andExpect(header().string("ETag", "\"2\""))
                .andExpect(jsonPath("$.definition.pricing.tests", hasSize(3)))
                .andExpect(jsonPath("$.definition.pricing.tests[0].code").value("TIERS_CONAKRY_BIS"))
                .andExpect(jsonPath("$.definition.pricing.tests[0].expected.total").value("135000"))
                .andExpect(jsonPath("$.definition.pricing.tables[0].code").value("RC_BASE"));

        mvc.perform(get(TEST_VERSION + "/history").with(as("dt")))
                .andExpect(jsonPath("$.items[*].details.source").value(hasItem("XLSX")))
                .andExpect(jsonPath("$.items[*].details.tests").value(hasItem(3)));
        mvc.perform(get(TEST_VERSION + "/test-results").with(as("dt")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.outcomes[0].code").value("TIERS_CONAKRY_BIS"))
                .andExpect(jsonPath("$.status").value("PASSED"));
    }

    @Test
    void importer_sans_if_match_rend_428_et_perime_412() throws Exception {
        byte[] workbook = export(TESTS, "dt");

        importAs(TESTS, workbook, null, "dt")
                .andExpect(status().isPreconditionRequired())
                .andExpect(jsonPath("$.code").value("PRECONDITION_REQUIRED"));
        importAs(TESTS, workbook, "\"0\"", "dt")
                .andExpect(status().isPreconditionFailed())
                .andExpect(jsonPath("$.code").value("PRECONDITION_FAILED"));
    }

    @Test
    void importer_hors_brouillon_rend_409_et_au_juriste_403() throws Exception {
        String published = PRODUCTS + "/AUTO-PART-GN/versions/0.1/pricing/tests/workbook";

        importAs(published, export(published, "dt"), "\"0\"", "dt")
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("INVALID_STATE_TRANSITION"));
        importAs(TESTS, export(TESTS, "dt"), "\"1\"", "dj").andExpect(status().isForbidden());
    }

    @Test
    void une_cellule_fautive_rend_400_avec_son_adresse() throws Exception {
        byte[] workbook = edited(export(TESTS, "dt"), 1, 5, "sept");

        importAs(TESTS, workbook, "\"1\"", "dt")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.errors[0].pointer").value("/workbook/0/F2"))
                .andExpect(jsonPath("$.errors[0].message", containsString("puissanceFiscale")));
        mvc.perform(get(TEST_VERSION).with(as("dt"))).andExpect(header().string("ETag", "\"1\""));
    }

    @Test
    void importer_sans_modele_tarifaire_rend_400_sur_pricing() throws Exception {
        byte[] workbook = export(TESTS, "dt");
        ObjectNode bare = autoTestDefinition();
        bare.remove("pricing");
        define(bare, "\"1\"");

        importAs(TESTS, workbook, "\"2\"", "dt")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors[0].pointer").value("/pricing"));
    }
}
