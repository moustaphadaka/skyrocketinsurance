package com.skyrocket.core.product.studio;

import static com.skyrocket.core.product.studio.ProductCircuitApiTest.COMMERCIAL_START;
import static com.skyrocket.core.product.studio.ProductCircuitApiTest.action;
import static com.skyrocket.core.product.studio.ProductCircuitApiTest.publishBody;
import static com.skyrocket.core.product.studio.ProductStudioApiTest.PRODUCTS;
import static com.skyrocket.core.product.studio.ProductStudioApiTest.TEST_VERSION;
import static com.skyrocket.core.product.studio.ProductStudioApiTest.as;
import static com.skyrocket.core.product.studio.ProductStudioApiTest.autoTestDefinition;
import static com.skyrocket.core.product.studio.ProductStudioApiTest.newTenant;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.skyrocket.core.support.IntegrationTest;
import com.skyrocket.core.support.OwnerDatabase;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.JwtRequestPostProcessor;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

/** Le circuit de visas ouvre et ferme les tâches de la corbeille, dans la transaction de chaque visa (§4.4). */
class StudioTasksTest extends IntegrationTest {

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

    String draft(boolean thirdPartyCarrier) throws Exception {
        mvc.perform(post(PRODUCTS)
                        .contentType(MediaType.APPLICATION_JSON)
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .content("""
                                {"code": "AUTO-TEST-GN", "lineOfBusiness": "AUTOMOBILE", "jurisdiction": "GN",
                                 "currency": "GNF", "name": {"fr": "Auto Test Guinée"}, "thirdPartyCarrier": %s}
                                """.formatted(thirdPartyCarrier))
                        .with(user("dt")))
                .andExpect(status().isCreated());
        return mvc.perform(put(TEST_VERSION + "/definition")
                        .contentType(MediaType.APPLICATION_JSON)
                        .header("If-Match", "\"0\"")
                        .content(Fixtures.JSON.writeValueAsString(autoTestDefinition()))
                        .with(user("dt")))
                .andExpect(status().isOk())
                .andReturn().getResponse().getHeader("ETag");
    }

    ResultActions perform(String path, String ifMatch, String body, String who) throws Exception {
        return mvc.perform(action(path, ifMatch, body, UUID.randomUUID().toString()).with(user(who)));
    }

    String step(String path, String ifMatch, String body, String who) throws Exception {
        return perform(path, ifMatch, body, who).andExpect(status().isOk()).andReturn().getResponse().getHeader("ETag");
    }

    /** Tâches du locataire, par création : « type statut issue file exclus titre lien ». */
    List<String> tasks() throws SQLException {
        List<String> tasks = new ArrayList<>();
        try (Connection owner = OwnerDatabase.connect();
                ResultSet rs = owner.createStatement().executeQuery(
                        "select kind, status, coalesce(outcome, '-'), queue, array_to_string(excluded_subjects, ','),"
                                + " title_fr, link from task.task where tenant_id = '" + tenant + "' order by created_at, id")) {
            while (rs.next()) {
                tasks.add(String.join(" ", rs.getString(1), rs.getString(2), rs.getString(3), rs.getString(4),
                        "[" + rs.getString(5) + "]", rs.getString(6), rs.getString(7)));
            }
        }
        return tasks;
    }

    @Test
    void soumettre_ouvre_la_revue_juridique_sans_l_auteur() throws Exception {
        step("submit", draft(true), "{}", "dt");

        assertThat(tasks()).containsExactly(
                "PRODUCT_LEGAL_REVIEW OPEN - LEGAL_REVIEWER [sub-dt] Revue juridique de AUTO-TEST-GN 1.0"
                        + " /produits/atelier/AUTO-TEST-GN/1.0");
    }

    @Test
    void le_visa_juridique_ouvre_le_visa_du_porteur_tiers_ou_la_publication() throws Exception {
        step("legal-review/approve", step("submit", draft(true), "{}", "dt"), "{}", "dj");

        assertThat(tasks()).containsExactly(
                "PRODUCT_LEGAL_REVIEW COMPLETED APPROVED LEGAL_REVIEWER [sub-dt] Revue juridique de AUTO-TEST-GN 1.0"
                        + " /produits/atelier/AUTO-TEST-GN/1.0",
                "PRODUCT_CARRIER_REVIEW OPEN - RISK_CARRIER [sub-dj,sub-dt] Visa du porteur pour AUTO-TEST-GN 1.0"
                        + " /produits/atelier/AUTO-TEST-GN/1.0");
    }

    @Test
    void sans_porteur_tiers_le_visa_juridique_ouvre_la_publication() throws Exception {
        step("legal-review/approve", step("submit", draft(false), "{}", "dt"), "{}", "dj");

        assertThat(tasks()).last().isEqualTo(
                "PRODUCT_PUBLICATION OPEN - TENANT_ADMIN [sub-dj] Publier AUTO-TEST-GN 1.0 /produits/atelier/AUTO-TEST-GN/1.0");
    }

    @Test
    void une_demande_de_corrections_ouvre_la_reprise_et_la_soumission_la_ferme() throws Exception {
        String etag = step("submit", draft(true), "{}", "dt");
        etag = step("legal-review/request-changes", etag, "{\"comment\": \"Préciser les exclusions.\"}", "dj");

        assertThat(tasks()).extracting(task -> task.substring(0, task.indexOf(" [")))
                .containsExactly(
                        "PRODUCT_LEGAL_REVIEW COMPLETED CHANGES_REQUESTED LEGAL_REVIEWER",
                        "PRODUCT_REWORK OPEN - PRODUCT_DESIGNER");
        assertThat(tasks().get(1)).contains("Corriger AUTO-TEST-GN 1.0");

        step("submit", etag, "{}", "dt");

        assertThat(tasks()).extracting(task -> task.substring(0, task.indexOf(" [")))
                .containsExactly(
                        "PRODUCT_LEGAL_REVIEW COMPLETED CHANGES_REQUESTED LEGAL_REVIEWER",
                        "PRODUCT_REWORK COMPLETED SUBMITTED PRODUCT_DESIGNER",
                        "PRODUCT_LEGAL_REVIEW OPEN - LEGAL_REVIEWER");
    }

    @Test
    void les_corrections_du_porteur_ouvrent_la_reprise() throws Exception {
        String etag = step("legal-review/approve", step("submit", draft(true), "{}", "dt"), "{}", "dj");
        step("carrier-review/request-changes", etag, "{\"comment\": \"Revoir la franchise.\"}", "porteur");

        assertThat(tasks()).extracting(task -> task.substring(0, task.indexOf(" [")))
                .containsExactly(
                        "PRODUCT_LEGAL_REVIEW COMPLETED APPROVED LEGAL_REVIEWER",
                        "PRODUCT_CARRIER_REVIEW COMPLETED CHANGES_REQUESTED RISK_CARRIER",
                        "PRODUCT_REWORK OPEN - PRODUCT_DESIGNER");
    }

    @Test
    void rejeter_ferme_la_revue_sans_rien_ouvrir() throws Exception {
        step("legal-review/reject", step("submit", draft(true), "{}", "dt"), "{\"reason\": \"Hors stratégie.\"}", "dj");

        assertThat(tasks()).extracting(task -> task.substring(0, task.indexOf(" [")))
                .containsExactly("PRODUCT_LEGAL_REVIEW COMPLETED REJECTED LEGAL_REVIEWER");
    }

    @Test
    void publier_ferme_la_derniere_tache() throws Exception {
        String etag = step("legal-review/approve", step("submit", draft(true), "{}", "dt"), "{}", "dj");
        etag = step("carrier-review/approve", etag, "{}", "porteur");
        step("publish", etag, publishBody(COMMERCIAL_START), "adm");

        assertThat(tasks()).extracting(task -> task.substring(0, task.indexOf(" [")))
                .containsExactly(
                        "PRODUCT_LEGAL_REVIEW COMPLETED APPROVED LEGAL_REVIEWER",
                        "PRODUCT_CARRIER_REVIEW COMPLETED APPROVED RISK_CARRIER",
                        "PRODUCT_PUBLICATION COMPLETED PUBLISHED TENANT_ADMIN");
        assertThat(tasks().get(2)).contains("[sub-dj,sub-porteur]");
    }

    @Test
    void une_transition_refusee_ne_touche_pas_aux_taches() throws Exception {
        String etag = step("submit", draft(true), "{}", "dt");
        List<String> before = tasks();

        perform("legal-review/approve", "\"0\"", "{}", "dj").andExpect(status().isPreconditionFailed());
        perform("legal-review/request-changes", etag, "{}", "dj").andExpect(status().isBadRequest());
        perform("publish", etag, publishBody(COMMERCIAL_START), "adm").andExpect(status().isConflict());

        assertThat(tasks()).isEqualTo(before);
    }
}
