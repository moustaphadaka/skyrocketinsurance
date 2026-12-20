package com.skyrocket.core.product.studio;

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
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.skyrocket.core.product.studio.definition.DecisionTableWorkbook;
import com.skyrocket.core.support.IntegrationTest;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.UUID;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.JwtRequestPostProcessor;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/**
 * Export et import Excel d'une table de décision (contrat {@code product-studio.yaml}) : la ressource
 * {@code …/pricing/tables/{table}} en {@code application/vnd.openxmlformats-officedocument.spreadsheetml.sheet}.
 */
class DecisionTableExcelApiTest extends IntegrationTest {

    static final String XLSX = DecisionTableWorkbook.MEDIA_TYPE;
    static final String RC_BASE = TEST_VERSION + "/pricing/tables/RC_BASE";
    static final String TAUX_VOL = TEST_VERSION + "/pricing/tables/TAUX_VOL";

    @Autowired
    MockMvc mvc;

    UUID tenant;

    @BeforeEach
    void draftAutoTest() throws Exception {
        tenant = newTenant();
        seedPublishedAuto(tenant);
        mvc.perform(postJson(PRODUCTS, createBody("AUTO-TEST-GN")).with(as("dt"))).andExpect(status().isCreated());
        mvc.perform(put(TEST_VERSION + "/definition")
                        .contentType(MediaType.APPLICATION_JSON)
                        .header("If-Match", "\"0\"")
                        .content(Fixtures.JSON.writeValueAsString(autoTestDefinition()))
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

    MockHttpServletRequestBuilder importing(String path, byte[] workbook, String ifMatch, String who) {
        MockHttpServletRequestBuilder request = put(path).contentType(XLSX).content(workbook).with(as(who));
        if (ifMatch != null) {
            request.header("If-Match", ifMatch);
        }
        return request;
    }

    ResultActions importAs(String path, byte[] workbook, String ifMatch) throws Exception {
        return mvc.perform(importing(path, workbook, ifMatch, "dt"));
    }

    /** Classeur exporté dont la cellule {@code address} de la grille reçoit {@code value} (null : vide). */
    static byte[] edited(byte[] workbook, int row, int column, Object value) throws IOException {
        try (Workbook book = new XSSFWorkbook(new ByteArrayInputStream(workbook));
                ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            var cell = book.getSheetAt(0).getRow(row).getCell(column);
            switch (value) {
                case null -> cell.setBlank();
                case Number number -> cell.setCellValue(number.doubleValue());
                default -> cell.setCellValue(value.toString());
            }
            book.write(out);
            return out.toByteArray();
        }
    }

    @Test
    void l_export_rend_le_classeur_de_la_table() throws Exception {
        byte[] workbook = mvc.perform(get(RC_BASE).accept(XLSX).with(as("dt")))
                .andExpect(status().isOk())
                .andExpect(header().string("Content-Type", XLSX))
                .andExpect(header().string("Content-Disposition", containsString("AUTO-TEST-GN-1.0-RC_BASE.xlsx")))
                .andReturn()
                .getResponse()
                .getContentAsByteArray();

        assertThat(DecisionTableWorkbook.read(workbook).rows()).hasSize(3);
        assertThat(DecisionTableWorkbook.read(export(RC_BASE, "dj")).code()).isEqualTo("RC_BASE");
    }

    @Test
    void l_import_remplace_la_table_et_rend_le_nouvel_etag() throws Exception {
        byte[] workbook = edited(export(RC_BASE, "dt"), 3, 2, 160000);

        importAs(RC_BASE, workbook, "\"1\"")
                .andExpect(status().isOk())
                .andExpect(header().string("ETag", "\"2\""))
                .andExpect(jsonPath("$.definition.pricing.tables[0].code").value("RC_BASE"))
                .andExpect(jsonPath("$.definition.pricing.tables[0].label.fr").value("Prime RC de base"))
                .andExpect(jsonPath("$.definition.pricing.tables[0].rows[2].result").value("160000"))
                .andExpect(jsonPath("$.definition.pricing.tables[1].code").value("TAUX_VOL"));

        mvc.perform(get(TEST_VERSION + "/history").with(as("dt")))
                .andExpect(jsonPath("$.items[*].details.table").value(hasItem("RC_BASE")))
                .andExpect(jsonPath("$.items[*].details.source").value(hasItem("XLSX")));
    }

    @Test
    void l_import_sans_if_match_donne_428_et_avec_un_etag_perime_412() throws Exception {
        byte[] workbook = export(RC_BASE, "dt");

        importAs(RC_BASE, workbook, null)
                .andExpect(status().isPreconditionRequired())
                .andExpect(jsonPath("$.code").value("PRECONDITION_REQUIRED"));
        importAs(RC_BASE, workbook, "\"0\"")
                .andExpect(status().isPreconditionFailed())
                .andExpect(jsonPath("$.code").value("PRECONDITION_FAILED"));
    }

    @Test
    void l_import_du_classeur_d_une_autre_table_est_refuse() throws Exception {
        importAs(RC_BASE, export(TAUX_VOL, "dt"), "\"1\"")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.errors[0].pointer").value("/workbook/1/B1"))
                .andExpect(jsonPath("$.errors[0].message", containsString("TAUX_VOL")))
                .andExpect(jsonPath("$.errors[0].message", containsString("RC_BASE")));
    }

    @Test
    void un_classeur_illisible_donne_400_avec_le_pointeur_de_la_cellule() throws Exception {
        byte[] workbook = edited(export(RC_BASE, "dt"), 2, 1, null);

        mvc.perform(importing(RC_BASE, workbook, "\"1\"", "dt").header("Accept-Language", "en"))
                .andExpect(status().isBadRequest())
                .andExpect(header().string("Content-Language", "en"))
                .andExpect(jsonPath("$.errors[0].pointer").value("/workbook/0/B3"))
                .andExpect(jsonPath("$.errors[0].message", containsString("cell B3")));
    }

    @Test
    void une_table_inconnue_donne_404() throws Exception {
        mvc.perform(get(TEST_VERSION + "/pricing/tables/INCONNUE").accept(XLSX).with(as("dt")))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("RESOURCE_NOT_FOUND"))
                .andExpect(jsonPath("$.detail", containsString("INCONNUE")));
        importAs(TEST_VERSION + "/pricing/tables/INCONNUE", export(RC_BASE, "dt"), "\"1\"")
                .andExpect(status().isNotFound());
    }

    @Test
    void l_import_est_refuse_hors_brouillon_et_au_juriste() throws Exception {
        String published = PRODUCTS + "/AUTO-PART-GN/versions/0.1/pricing/tables/RC_BASE";
        byte[] workbook = export(published, "dt");

        importAs(published, workbook, "\"0\"")
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("INVALID_STATE_TRANSITION"));
        mvc.perform(importing(RC_BASE, export(RC_BASE, "dt"), "\"1\"", "dj"))
                .andExpect(status().isForbidden());
    }

    @Test
    void un_classeur_trop_volumineux_donne_400() throws Exception {
        importAs(RC_BASE, new byte[DecisionTableWorkbook.MAX_BYTES + 1], "\"1\"")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors[0].pointer").value("/workbook"));
    }

    @Test
    void un_autre_type_de_contenu_donne_415() throws Exception {
        mvc.perform(put(RC_BASE)
                        .contentType(MediaType.APPLICATION_JSON)
                        .header("If-Match", "\"1\"")
                        .content("{}")
                        .with(as("dt")))
                .andExpect(status().isUnsupportedMediaType());
    }
}
