package com.skyrocket.core.referential;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.skyrocket.core.common.tenancy.TenantContext;
import com.skyrocket.core.common.xlsx.WorkbookGuard;
import com.skyrocket.core.support.IntegrationTest;
import com.skyrocket.core.support.OwnerDatabase;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.JwtRequestPostProcessor;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/**
 * Export public et import réservé à {@code PLATFORM_ADMIN} d'une liste de référentiel. Les tests travaillent sur des
 * juridictions fictives (XA, XB…) effacées après chaque test : les listes sont communes à toute la plateforme.
 */
class ReferentialImportApiTest extends IntegrationTest {

    static final String XLSX = WorkbookGuard.MEDIA_TYPE;

    @Autowired
    MockMvc mvc;

    @Autowired
    JdbcClient jdbc;

    UUID tenant;

    @BeforeEach
    void platformTenant() {
        tenant = UUID.randomUUID();
        OwnerDatabase.execute("insert into org.tenant (id, code, name) values ('" + tenant + "', 'PLT-"
                + tenant.toString().substring(0, 8).toUpperCase() + "', 'Plateforme')");
    }

    @AfterEach
    void eraseTestJurisdictions() {
        OwnerDatabase.execute(
                "delete from referential.code_list_item where jurisdiction like 'X_'",
                "delete from referential.code_list_scope where jurisdiction like 'X_'");
    }

    JwtRequestPostProcessor as(String role) {
        return jwt().jwt(token -> token.subject("sub-" + role)
                .claim("preferred_username", role.toLowerCase())
                .claim("tenant_id", tenant.toString())
                .claim("realm_access", Map.of("roles", List.of(role))));
    }

    static String workbook(String list) {
        return "/api/v1/referentials/" + list + "/workbook";
    }

    byte[] export(String list, String jurisdiction) throws Exception {
        return mvc.perform(get(workbook(list)).param("jurisdiction", jurisdiction).accept(XLSX))
                .andExpect(status().isOk())
                .andReturn()
                .getResponse()
                .getContentAsByteArray();
    }

    ResultActions importAs(String role, String list, String jurisdiction, byte[] bytes, String ifMatch) throws Exception {
        MockHttpServletRequestBuilder request = put(workbook(list))
                .param("jurisdiction", jurisdiction)
                .contentType(XLSX)
                .content(bytes)
                .with(as(role));
        if (ifMatch != null) {
            request.header("If-Match", ifMatch);
        }
        return mvc.perform(request);
    }

    static byte[] sheet(CodeList list, String jurisdiction, List<CodeListItem> items) {
        return ReferentialWorkbook.write(list, jurisdiction, items, "fr");
    }

    static CodeListItem item(String code, String jurisdiction, String parent, int rank) {
        return new CodeListItem(code, jurisdiction, parent, new Labels(code, code), Map.of(), null, null, rank);
    }

    static CodeList list(String code, String parentList) {
        return new CodeList(UUID.randomUUID(), code, new Labels(code, code), null, parentList, List.of(), List.of());
    }

    @Test
    void l_export_est_public_et_porte_la_revision_en_etag() throws Exception {
        mvc.perform(get(workbook("ADMIN_DIVISION")).param("jurisdiction", "GN").accept(XLSX))
                .andExpect(status().isOk())
                .andExpect(header().string("ETag", "\"1\""))
                .andExpect(header().string("Content-Disposition", containsString("ADMIN_DIVISION-GN.xlsx")));
        byte[] bytes = export("ADMIN_DIVISION", "GN");

        CodeList divisions = new CodeList(UUID.randomUUID(), "ADMIN_DIVISION", new Labels("a", "a"), null,
                "ADMIN_DIVISION", List.of(new Attribute("level", AttributeType.TEXT, new Labels("Niveau", "Level"), true)),
                List.of());
        ReferentialWorkbook.Sheet read = ReferentialWorkbook.read(divisions, "GN", bytes, java.util.Set.of());
        assertThat(read.items()).hasSize(46);
        assertThat(read.items().get(1).code()).isEqualTo("R-CONAKRY");
        assertThat(read.status()).isEqualTo(ValidationStatus.TO_VALIDATE);
    }

    @Test
    void une_juridiction_sans_elements_s_exporte_vide_avec_l_etag_0() throws Exception {
        mvc.perform(get(workbook("VEHICLE_KIND")).param("jurisdiction", "XA").accept(XLSX))
                .andExpect(status().isOk())
                .andExpect(header().string("ETag", "\"0\""));
    }

    @Test
    void l_import_est_reserve_a_l_administrateur_de_la_plateforme() throws Exception {
        byte[] bytes = sheet(list("VEHICLE_KIND", null), "XA", List.of(item("VP", "XA", null, 10)));

        importAs("TENANT_ADMIN", "VEHICLE_KIND", "XA", bytes, "\"0\"")
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("ACCESS_DENIED"));
        mvc.perform(put(workbook("VEHICLE_KIND")).param("jurisdiction", "XA").contentType(XLSX).content(bytes))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void l_import_exige_la_revision_lue() throws Exception {
        byte[] bytes = sheet(list("VEHICLE_KIND", null), "XB", List.of(item("VP", "XB", null, 10)));

        importAs("PLATFORM_ADMIN", "VEHICLE_KIND", "XB", bytes, null)
                .andExpect(status().is(428))
                .andExpect(jsonPath("$.code").value("PRECONDITION_REQUIRED"));
        importAs("PLATFORM_ADMIN", "VEHICLE_KIND", "XB", bytes, "\"0\"")
                .andExpect(status().isOk())
                .andExpect(header().string("ETag", "\"1\""));
        importAs("PLATFORM_ADMIN", "VEHICLE_KIND", "XB", bytes, "\"0\"")
                .andExpect(status().is(412))
                .andExpect(jsonPath("$.code").value("PRECONDITION_FAILED"));
    }

    @Test
    void un_import_reussi_remplace_les_elements_et_est_journalise() throws Exception {
        CodeList kinds = list("VEHICLE_KIND", null);
        importAs("PLATFORM_ADMIN", "VEHICLE_KIND", "XC", sheet(kinds, "XC",
                        List.of(item("VP", "XC", null, 10), item("MOTO", "XC", null, 20))), "\"0\"")
                .andExpect(status().isOk());

        importAs("PLATFORM_ADMIN", "VEHICLE_KIND", "XC", sheet(kinds, "XC",
                        List.of(item("TRICYCLE", "XC", null, 10), item("VP", "XC", null, 20))), "\"1\"")
                .andExpect(status().isOk())
                .andExpect(header().string("ETag", "\"2\""))
                .andExpect(jsonPath("$.jurisdiction").value("XC"))
                .andExpect(jsonPath("$.status").value("TO_VALIDATE"))
                .andExpect(jsonPath("$.revision").value(2))
                .andExpect(jsonPath("$.itemCount").value(2));

        mvc.perform(get("/api/v1/referentials/VEHICLE_KIND/items").param("jurisdiction", "XC"))
                .andExpect(jsonPath("$.items[0].code").value("TRICYCLE"))
                .andExpect(jsonPath("$.items[1].code").value("VP"))
                .andExpect(jsonPath("$.items.length()").value(2));
        List<String> actions = TenantContext.callAs(tenant, () -> jdbc.sql("""
                        select action || ' ' || object_label || ' ' || (details ->> 'revision')
                        from audit.entry where object_type = 'REFERENTIAL' order by sequence
                        """)
                .query(String.class)
                .list());
        assertThat(actions).containsExactly("referential.updated VEHICLE_KIND XC 1", "referential.updated VEHICLE_KIND XC 2");
    }

    @Test
    void un_classeur_d_une_autre_juridiction_est_refuse_sans_rien_modifier() throws Exception {
        byte[] bytes = sheet(list("VEHICLE_KIND", null), "XE", List.of(item("VP", "XE", null, 10)));

        importAs("PLATFORM_ADMIN", "VEHICLE_KIND", "XD", bytes, "\"0\"")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors[0].pointer").value("/workbook/1/B2"))
                .andExpect(jsonPath("$.errors[0].code").value("OTHER_JURISDICTION"));
        mvc.perform(get("/api/v1/referentials/VEHICLE_KIND/items").param("jurisdiction", "XD"))
                .andExpect(jsonPath("$.items.length()").value(0));
    }

    @Test
    void supprimer_une_marque_encore_parente_d_un_modele_est_refuse() throws Exception {
        importAs("PLATFORM_ADMIN", "VEHICLE_MAKE", "XF", sheet(list("VEHICLE_MAKE", null), "XF",
                        List.of(item("TOYOTA", "XF", null, 10), item("FORD", "XF", null, 20))), "\"0\"")
                .andExpect(status().isOk());
        importAs("PLATFORM_ADMIN", "VEHICLE_MODEL", "XF", sheet(list("VEHICLE_MODEL", "VEHICLE_MAKE"), "XF",
                        List.of(item("COROLLA", "XF", "TOYOTA", 10))), "\"0\"")
                .andExpect(status().isOk());

        importAs("PLATFORM_ADMIN", "VEHICLE_MAKE", "XF", sheet(list("VEHICLE_MAKE", null), "XF",
                        List.of(item("FORD", "XF", null, 10))), "\"1\"")
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("RESOURCE_IN_USE"))
                .andExpect(jsonPath("$.errors[0].code").value("IN_USE"))
                .andExpect(jsonPath("$.errors[0].message", containsString("TOYOTA")));
        importAs("PLATFORM_ADMIN", "VEHICLE_MODEL", "XF", sheet(list("VEHICLE_MODEL", "VEHICLE_MAKE"), "XF",
                        List.of(item("FIESTA", "XF", "OPEL", 10))), "\"1\"")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors[0].pointer").value("/workbook/0/B2"))
                .andExpect(jsonPath("$.errors[0].code").value("UNKNOWN_PARENT"));
    }

    @Test
    void l_import_d_une_liste_inconnue_donne_404() throws Exception {
        importAs("PLATFORM_ADMIN", "INCONNUE", "XA", new byte[] {1}, "\"0\"").andExpect(status().isNotFound());
    }
}
