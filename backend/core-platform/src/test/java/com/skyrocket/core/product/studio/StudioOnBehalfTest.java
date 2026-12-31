package com.skyrocket.core.product.studio;

import static com.skyrocket.core.common.tenancy.TenantContext.callAs;
import static com.skyrocket.core.product.studio.ProductCircuitApiTest.action;
import static com.skyrocket.core.product.studio.ProductStudioApiTest.PRODUCTS;
import static com.skyrocket.core.product.studio.ProductStudioApiTest.TEST_VERSION;
import static com.skyrocket.core.product.studio.ProductStudioApiTest.as;
import static com.skyrocket.core.product.studio.ProductStudioApiTest.autoTestDefinition;
import static com.skyrocket.core.product.studio.ProductStudioApiTest.newTenant;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.skyrocket.core.common.security.Actor;
import com.skyrocket.core.org.AdminCodeService;
import com.skyrocket.core.support.IntegrationTest;
import com.skyrocket.core.support.OwnerDatabase;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.JwtRequestPostProcessor;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

/** Visas du circuit produit au nom de la Direction juridique, par l'administrateur (ADR-0049). */
class StudioOnBehalfTest extends IntegrationTest {

    static final String ADMIN_CODE = "48213907";
    static final String ON_BEHALF =
            "\"onBehalf\": {\"reason\": \"Direction juridique absente, lancement urgent\", \"code\": \"" + ADMIN_CODE
                    + "\"}";
    static final String LINK = "/produits/atelier/AUTO-TEST-GN/1.0";

    @Autowired
    MockMvc mvc;

    @Autowired
    AdminCodeService codes;

    UUID tenant;

    @BeforeEach
    void tenantWithAdminCode() {
        tenant = newTenant();
        callAs(tenant, () -> codes.define(new Actor("sub-adm", "adm", Set.of("TENANT_ADMIN")), ADMIN_CODE, null));
    }

    JwtRequestPostProcessor user(String who) {
        return as(who, tenant);
    }

    /** Version AUTO-TEST-GN 1.0 soumise par la conception ; renvoie son ETag. */
    String submitted() throws Exception {
        mvc.perform(post(PRODUCTS)
                        .contentType(MediaType.APPLICATION_JSON)
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .content("""
                                {"code": "AUTO-TEST-GN", "lineOfBusiness": "AUTOMOBILE", "jurisdiction": "GN",
                                 "currency": "GNF", "name": {"fr": "Auto Test Guinée"}, "thirdPartyCarrier": false}
                                """)
                        .with(user("dt")))
                .andExpect(status().isCreated());
        String etag = mvc.perform(put(TEST_VERSION + "/definition")
                        .contentType(MediaType.APPLICATION_JSON)
                        .header("If-Match", "\"0\"")
                        .content(Fixtures.JSON.writeValueAsString(autoTestDefinition()))
                        .with(user("dt")))
                .andExpect(status().isOk())
                .andReturn().getResponse().getHeader("ETag");
        return perform("submit", etag, "{}", "dt").andExpect(status().isOk()).andReturn().getResponse()
                .getHeader("ETag");
    }

    ResultActions perform(String path, String ifMatch, String body, String who) throws Exception {
        return mvc.perform(action(path, ifMatch, body, UUID.randomUUID().toString()).with(user(who)));
    }

    /** Tâches de la version : « type statut issue file ». */
    List<String> versionTasks() throws SQLException {
        List<String> tasks = new ArrayList<>();
        try (Connection owner = OwnerDatabase.connect();
                ResultSet rs = owner.createStatement().executeQuery(
                        "select kind, status, coalesce(outcome, '-'), queue from task.task where tenant_id = '" + tenant
                                + "' and link = '" + LINK + "' order by created_at, id")) {
            while (rs.next()) {
                tasks.add(String.join(" ", rs.getString(1), rs.getString(2), rs.getString(3), rs.getString(4)));
            }
        }
        return tasks;
    }

    String audit(String action) {
        return OwnerDatabase.queryForString("select details::text from audit.entry where tenant_id = '" + tenant
                + "' and action = '" + action + "' order by sequence desc limit 1");
    }

    @Test
    void le_visa_juridique_au_nom_de_passe_et_previent_la_direction_juridique() throws Exception {
        String etag = submitted();

        perform("legal-review/approve", etag, "{\"comment\": \"Conforme.\", " + ON_BEHALF + "}", "adm")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("LEGALLY_APPROVED"))
                .andExpect(jsonPath("$._templates.approveLegalOnBehalf").doesNotExist());

        assertThat(audit("product.version.approve_legal"))
                .contains("\"onBehalf\": true")
                .contains("\"onBehalfOf\": \"LEGAL_REVIEWER\"")
                .contains("\"fourEyesLifted\": false")
                .contains("\"onBehalfReason\": \"Direction juridique absente, lancement urgent\"")
                .contains("\"comment\": \"Conforme.\"")
                .doesNotContain(ADMIN_CODE);
        assertThat(versionTasks()).containsExactly(
                "PRODUCT_LEGAL_REVIEW COMPLETED APPROVED_ON_BEHALF LEGAL_REVIEWER",
                "PRODUCT_PUBLICATION OPEN - TENANT_ADMIN",
                "INFORMATION_NOTICE OPEN - LEGAL_REVIEWER");
    }

    @Test
    void la_vue_annonce_le_gabarit_au_nom_de_seulement_a_l_administrateur() throws Exception {
        submitted();

        mvc.perform(get(TEST_VERSION).with(user("adm")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$._templates.approveLegal").doesNotExist())
                .andExpect(jsonPath("$._templates.approveLegalOnBehalf.target")
                        .value(org.hamcrest.Matchers.endsWith(TEST_VERSION + "/legal-review/approve")))
                .andExpect(jsonPath("$._templates.approveLegalOnBehalf.title")
                        .value("Donner le visa juridique au nom de la Direction juridique…"))
                .andExpect(jsonPath("$._templates.rejectOnBehalf.properties[0].name").value("reason"));
        mvc.perform(get(TEST_VERSION).with(user("dt")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$._templates.approveLegalOnBehalf").doesNotExist());
    }

    @Test
    void le_rejet_au_nom_de_exige_toujours_son_motif() throws Exception {
        String etag = submitted();

        perform("legal-review/reject", etag, "{" + ON_BEHALF + "}", "adm")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors[0].pointer").value("/reason"));
        assertThat(versionTasks()).containsExactly("PRODUCT_LEGAL_REVIEW OPEN - LEGAL_REVIEWER");
    }

    @Test
    void un_administrateur_seul_vise_puis_publie_au_nom_d_un_autre_quatre_yeux_leves() throws Exception {
        String visa = perform("legal-review/approve", submitted(), "{" + ON_BEHALF + "}", "adm")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$._templates.publish").doesNotExist())
                .andExpect(jsonPath("$._templates.publishOnBehalf.title")
                        .value("Publier au nom d'un autre administrateur…"))
                .andReturn().getResponse().getHeader("ETag");

        perform("publish", visa, "{\"commercialStart\": \"" + ProductCircuitApiTest.COMMERCIAL_START + "\", "
                        + ON_BEHALF + "}", "adm")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("PUBLISHED"));

        assertThat(audit("product.version.publish"))
                .contains("\"onBehalfOf\": \"TENANT_ADMIN\"")
                .contains("\"fourEyesLifted\": true");
        assertThat(versionTasks()).containsExactly(
                "PRODUCT_LEGAL_REVIEW COMPLETED APPROVED_ON_BEHALF LEGAL_REVIEWER",
                "PRODUCT_PUBLICATION COMPLETED PUBLISHED_ON_BEHALF TENANT_ADMIN",
                "INFORMATION_NOTICE OPEN - LEGAL_REVIEWER",
                "INFORMATION_NOTICE OPEN - TENANT_ADMIN");
    }

    @Test
    void la_direction_juridique_n_a_pas_besoin_du_recours() throws Exception {
        String etag = submitted();

        perform("legal-review/approve", etag, "{" + ON_BEHALF + "}", "dj")
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("ACCESS_DENIED"));
        perform("legal-review/approve", etag, "{}", "dj").andExpect(status().isOk());
    }
}
