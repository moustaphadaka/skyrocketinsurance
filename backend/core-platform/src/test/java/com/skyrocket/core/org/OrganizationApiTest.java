package com.skyrocket.core.org;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.contains;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.skyrocket.core.support.IntegrationTest;
import com.skyrocket.core.support.OwnerDatabase;
import java.sql.Connection;
import java.sql.ResultSet;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.JwtRequestPostProcessor;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

/** API de l'organisation (§3.3) : arbre des organisations, création, modification, marque du locataire. */
class OrganizationApiTest extends IntegrationTest {

    @Autowired
    MockMvc mvc;

    UUID tenant;

    @BeforeEach
    void tenant() throws Exception {
        tenant = OrgFixtures.tenant();
        create("SIEGE", "HEAD_OFFICE", "DIST", null).andExpect(status().isCreated());
        create("AG-B", "AGENCY", "DIST", "SIEGE").andExpect(status().isCreated());
        create("AG-A", "AGENCY", "DIST", "SIEGE").andExpect(status().isCreated());
        create("PV-1", "POINT_OF_SALE", "DIST", "AG-A").andExpect(status().isCreated());
        create("PORTEUR", "HEAD_OFFICE", "CARR", null).andExpect(status().isCreated());
    }

    JwtRequestPostProcessor as(String username, String role) {
        return jwt().jwt(token -> token.subject("sub-" + username)
                .claim("preferred_username", username)
                .claim("tenant_id", tenant.toString())
                .claim("realm_access", Map.of("roles", List.of(role))));
    }

    JwtRequestPostProcessor admin() {
        return as("adm", "TENANT_ADMIN");
    }

    ResultActions create(String code, String kind, String legalEntity, String parent) throws Exception {
        String parentJson = parent == null ? "" : ", \"parent\": \"" + parent + "\"";
        return mvc.perform(post("/api/v1/organizations")
                .with(admin())
                .header("Idempotency-Key", UUID.randomUUID().toString())
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                        {"code": "%s", "name": "Organisation %s", "kind": "%s", "legalEntity": "%s"%s}
                        """.formatted(code, code, kind, legalEntity, parentJson)));
    }

    ResultActions update(String code, String body, String ifMatch) throws Exception {
        var request = put("/api/v1/organizations/" + code)
                .with(admin())
                .contentType(MediaType.APPLICATION_JSON)
                .content(body);
        if (ifMatch != null) {
            request.header("If-Match", ifMatch);
        }
        return mvc.perform(request);
    }

    @Test
    void la_liste_des_organisations_suit_l_arbre() throws Exception {
        mvc.perform(get("/api/v1/organizations").with(as("dt", "PRODUCT_DESIGNER")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[*].code").value(contains("PORTEUR", "SIEGE", "AG-A", "PV-1", "AG-B")))
                .andExpect(jsonPath("$.items[*].depth").value(contains(0, 0, 1, 2, 1)))
                .andExpect(jsonPath("$.items[2].parent").value("SIEGE"))
                .andExpect(jsonPath("$.items[2].legalEntity").value("DIST"))
                .andExpect(jsonPath("$.items[2].kind").value("AGENCY"))
                .andExpect(jsonPath("$.items[2].status").value("ACTIVE"))
                .andExpect(jsonPath("$.items[2]._links.self.href").value("/api/v1/organizations/AG-A"));
        mvc.perform(get("/api/v1/legal-entities").with(as("dt", "PRODUCT_DESIGNER")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[*].code").value(contains("CARR", "DIST")))
                .andExpect(jsonPath("$.items[1].role").value("DISTRIBUTOR"))
                .andExpect(jsonPath("$.items[1].currency").value("GNF"));
    }

    @Test
    void creer_une_organisation_rend_201_et_l_ecrit_au_journal() throws Exception {
        create("AG-C", "AGENCY", "DIST", "SIEGE")
                .andExpect(status().isCreated())
                .andExpect(header().string("Location", "/api/v1/organizations/AG-C"))
                .andExpect(header().string("ETag", "\"0\""))
                .andExpect(jsonPath("$.code").value("AG-C"))
                .andExpect(jsonPath("$.parent").value("SIEGE"));

        mvc.perform(get("/api/v1/organizations/AG-C").with(as("dt", "PRODUCT_DESIGNER")))
                .andExpect(status().isOk())
                .andExpect(header().string("ETag", "\"0\""))
                .andExpect(jsonPath("$.name").value("Organisation AG-C"));
        assertThat(auditActions()).containsSubsequence("organization.created:SIEGE", "organization.created:AG-C");
    }

    @Test
    void un_code_deja_pris_rend_409() throws Exception {
        create("AG-A", "AGENCY", "DIST", "SIEGE")
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("RESOURCE_ALREADY_EXISTS"));
    }

    @Test
    void une_demande_mal_formee_signale_chaque_champ() throws Exception {
        mvc.perform(post("/api/v1/organizations")
                        .with(admin())
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"code\": \"ag c\", \"name\": \"\", \"kind\": \"BUREAU\", \"legalEntity\": \"INCONNUE\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors[*].pointer").value(contains("/code", "/name", "/kind", "/legalEntity")));
    }

    @Test
    void un_parent_d_une_autre_entite_legale_est_refuse() throws Exception {
        create("AG-X", "AGENCY", "DIST", "PORTEUR")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors[0].pointer").value("/parent"))
                .andExpect(jsonPath("$.errors[0].code").value("OTHER_LEGAL_ENTITY"));
        create("AG-Y", "AGENCY", "DIST", "NULLE-PART")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors[0].pointer").value("/parent"))
                .andExpect(jsonPath("$.errors[0].code").value("UNKNOWN_VALUE"));
    }

    @Test
    void deplacer_une_organisation_sous_un_descendant_est_refuse() throws Exception {
        update("AG-A", "{\"name\": \"Agence A\", \"parent\": \"PV-1\", \"status\": \"ACTIVE\"}", "\"0\"")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors[0].pointer").value("/parent"))
                .andExpect(jsonPath("$.errors[0].code").value("CYCLE"));
        update("AG-A", "{\"name\": \"Agence A\", \"parent\": \"AG-A\", \"status\": \"ACTIVE\"}", "\"0\"")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors[0].code").value("CYCLE"));

        update("PV-1", "{\"name\": \"Point de vente 1\", \"parent\": \"AG-B\", \"status\": \"ACTIVE\"}", "\"0\"")
                .andExpect(status().isOk())
                .andExpect(header().string("ETag", "\"1\""))
                .andExpect(jsonPath("$.parent").value("AG-B"))
                .andExpect(jsonPath("$.name").value("Point de vente 1"));
        assertThat(auditActions()).contains("organization.updated:PV-1");
    }

    @Test
    void fermer_une_organisation_qui_a_des_enfants_ouverts_est_refuse() throws Exception {
        update("AG-A", "{\"name\": \"Agence A\", \"parent\": \"SIEGE\", \"status\": \"CLOSED\"}", "\"0\"")
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("RESOURCE_IN_USE"));
        update("PV-1", "{\"name\": \"Point de vente 1\", \"parent\": \"AG-A\", \"status\": \"CLOSED\"}", "\"0\"")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("CLOSED"));
        // Une organisation fermée ne reçoit plus d'enfants.
        create("PV-2", "POINT_OF_SALE", "DIST", "PV-1")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors[0].code").value("CLOSED"));
    }

    @Test
    void sans_if_match_428_et_version_perimee_412() throws Exception {
        String body = "{\"name\": \"Agence A\", \"parent\": \"SIEGE\", \"status\": \"ACTIVE\"}";
        update("AG-A", body, null).andExpect(status().isPreconditionRequired());
        update("AG-A", body, "\"7\"").andExpect(status().isPreconditionFailed());
        update("INCONNUE", body, "\"0\"").andExpect(status().isNotFound());
    }

    @Test
    void un_concepteur_ne_peut_pas_creer_d_organisation() throws Exception {
        mvc.perform(post("/api/v1/organizations")
                        .with(as("dt", "PRODUCT_DESIGNER"))
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"code\": \"AG-Z\", \"name\": \"Z\", \"kind\": \"AGENCY\", \"legalEntity\": \"DIST\"}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("ACCESS_DENIED"));
        mvc.perform(put("/api/v1/brand")
                        .with(as("dt", "PRODUCT_DESIGNER"))
                        .header("If-Match", "\"0\"")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"displayName\": \"X\", \"primaryColor\": \"#000000\"}"))
                .andExpect(status().isForbidden());
    }

    @Test
    void la_marque_par_defaut_porte_le_nom_du_locataire() throws Exception {
        mvc.perform(get("/api/v1/brand").with(as("agent", "UNDERWRITER")))
                .andExpect(status().isOk())
                .andExpect(header().string("ETag", "\"0\""))
                .andExpect(jsonPath("$.displayName").value(org.hamcrest.Matchers.startsWith("Assureur ORG-")))
                .andExpect(jsonPath("$.primaryColor").value("#0B3D91"));

        mvc.perform(put("/api/v1/brand")
                        .with(admin())
                        .header("If-Match", "\"0\"")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"displayName\": \"Assureur Guinée\", \"primaryColor\": \"#AA3300\"}"))
                .andExpect(status().isOk())
                .andExpect(header().string("ETag", "\"1\""))
                .andExpect(jsonPath("$.displayName").value("Assureur Guinée"));
        mvc.perform(get("/api/v1/brand").with(as("agent", "UNDERWRITER")))
                .andExpect(jsonPath("$.primaryColor").value("#AA3300"));
        assertThat(auditActions()).contains("brand.updated:Assureur Guinée");
    }

    @Test
    void modifier_la_marque_avec_une_couleur_invalide_est_refuse() throws Exception {
        mvc.perform(put("/api/v1/brand")
                        .with(admin())
                        .header("If-Match", "\"0\"")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"displayName\": \"\", \"primaryColor\": \"rouge\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors[*].pointer").value(contains("/displayName", "/primaryColor")));
        mvc.perform(put("/api/v1/brand")
                        .with(admin())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"displayName\": \"X\", \"primaryColor\": \"#000000\"}"))
                .andExpect(status().isPreconditionRequired());
    }

    /** Actions journalisées pour ce locataire, « ACTION:libellé », dans l'ordre. */
    List<String> auditActions() throws Exception {
        List<String> actions = new ArrayList<>();
        try (Connection owner = OwnerDatabase.connect();
                ResultSet rs = owner.createStatement().executeQuery(
                        "select action, object_label from audit.entry where tenant_id = '" + tenant + "' order by sequence")) {
            while (rs.next()) {
                actions.add(rs.getString(1) + ":" + rs.getString(2));
            }
        }
        return actions;
    }
}
