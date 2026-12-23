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

import com.skyrocket.core.common.tenancy.TenantContext;
import com.skyrocket.core.support.InMemoryIdentityDirectory;
import com.skyrocket.core.support.IntegrationTest;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.JwtRequestPostProcessor;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

/** Utilisateurs du locataire : annuaire (Keycloak, ici en mémoire) joint aux rattachements de la plateforme. */
class UserApiTest extends IntegrationTest {

    @Autowired
    MockMvc mvc;

    @Autowired
    InMemoryIdentityDirectory directory;

    @Autowired
    OrgRepository org;

    UUID tenant;
    String admin;
    String agent;

    @BeforeEach
    void tenant() {
        tenant = OrgFixtures.tenant();
        String suffix = tenant.toString().substring(0, 8);
        admin = "adm-" + suffix;
        agent = "agent-" + suffix;
        TenantContext.callAs(tenant, () -> {
            org.insert(new Organization(null, "SIEGE", "Siège", OrganizationKind.HEAD_OFFICE, "DIST", null,
                    OrganizationStatus.ACTIVE, 0));
            org.insert(new Organization(null, "AG-1", "Agence 1", OrganizationKind.AGENCY, "DIST", "SIEGE",
                    OrganizationStatus.ACTIVE, 0));
            org.attach(admin, "SIEGE");
            return null;
        });
        directory.put(tenant, new DirectoryUser(admin, "Awa", "Admin", admin + "@exemple.gn", true, Set.of("TENANT_ADMIN")));
        directory.put(tenant, new DirectoryUser(agent, "Alpha", "Agent", agent + "@exemple.gn", true,
                Set.of("UNDERWRITER", "PLATFORM_ADMIN")));
    }

    JwtRequestPostProcessor as(String username, String... roles) {
        return jwt().jwt(token -> token.subject("sub-" + username)
                .claim("preferred_username", username)
                .claim("tenant_id", tenant.toString())
                .claim("realm_access", Map.of("roles", List.of(roles))));
    }

    ResultActions createUser(String json) throws Exception {
        return mvc.perform(post("/api/v1/users")
                .with(as(admin, "TENANT_ADMIN"))
                .header("Idempotency-Key", UUID.randomUUID().toString())
                .contentType(MediaType.APPLICATION_JSON)
                .content(json));
    }

    ResultActions updateAccess(String username, String json, String actor, String... roles) throws Exception {
        return mvc.perform(put("/api/v1/users/" + username + "/access")
                .with(as(actor, roles))
                .contentType(MediaType.APPLICATION_JSON)
                .content(json));
    }

    @Test
    void la_liste_joint_les_rattachements() throws Exception {
        mvc.perform(get("/api/v1/users").with(as(admin, "TENANT_ADMIN")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[*].username").value(contains(admin, agent)))
                .andExpect(jsonPath("$.items[0].organization").value("SIEGE"))
                .andExpect(jsonPath("$.items[0].roles").value(contains("TENANT_ADMIN")))
                .andExpect(jsonPath("$.items[0].firstName").value("Awa"))
                .andExpect(jsonPath("$.items[1].organization").doesNotExist())
                .andExpect(jsonPath("$.items[1].roles").value(contains("PLATFORM_ADMIN", "UNDERWRITER")))
                .andExpect(jsonPath("$.items[1].enabled").value(true));
    }

    @Test
    void creer_un_utilisateur_rattache_rend_le_mot_de_passe_temporaire_une_fois() throws Exception {
        String username = "nouveau-" + tenant.toString().substring(0, 8);
        createUser("""
                        {"username": "%s", "firstName": "Mariama", "lastName": "Camara", "email": "mariama@exemple.gn",
                         "organization": "AG-1", "roles": ["UNDERWRITER"]}
                        """.formatted(username))
                .andExpect(status().isCreated())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.user.username").value(username))
                .andExpect(jsonPath("$.user.organization").value("AG-1"))
                .andExpect(jsonPath("$.user.roles").value(contains("UNDERWRITER")))
                .andExpect(jsonPath("$.temporaryPassword").value("Temporaire1234567"));

        assertThat(directory.user(tenant, username)).isPresent();
        assertThat(TenantContext.callAs(tenant, () -> org.attachment(username))).contains("AG-1");
        mvc.perform(get("/api/v1/users").with(as(admin, "TENANT_ADMIN")))
                .andExpect(jsonPath("$.items[*].temporaryPassword").doesNotExist());
    }

    @Test
    void une_demande_mal_formee_signale_chaque_champ() throws Exception {
        createUser("""
                        {"username": "Majuscules", "firstName": "", "lastName": "Camara", "email": "pas-un-courriel",
                         "organization": "INCONNUE", "roles": ["UNDERWRITER", "SUPER"]}
                        """)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors[*].pointer")
                        .value(contains("/username", "/firstName", "/email", "/organization", "/roles/1")));
    }

    @Test
    void platform_admin_n_est_pas_attribuable() throws Exception {
        createUser("""
                        {"username": "op-%s", "firstName": "O", "lastName": "P", "email": "op@exemple.gn",
                         "organization": "SIEGE", "roles": ["PLATFORM_ADMIN"]}
                        """.formatted(tenant.toString().substring(0, 8)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors[0].pointer").value("/roles/0"))
                .andExpect(jsonPath("$.errors[0].code").value("NOT_ASSIGNABLE"));
    }

    @Test
    void un_utilisateur_d_un_autre_locataire_rend_404() throws Exception {
        UUID other = OrgFixtures.tenant();
        String stranger = "etranger-" + other.toString().substring(0, 8);
        directory.put(other, new DirectoryUser(stranger, "E", "T", "e@exemple.gn", true, Set.of("UNDERWRITER")));

        updateAccess(stranger, "{\"organization\": \"SIEGE\", \"roles\": [\"BROKER\"], \"enabled\": true}", admin,
                        "TENANT_ADMIN")
                .andExpect(status().isNotFound());
        assertThat(directory.user(other, stranger).orElseThrow().roles()).containsExactly("UNDERWRITER");
    }

    @Test
    void modifier_l_acces_rattache_et_garde_les_roles_non_attribuables() throws Exception {
        updateAccess(agent, "{\"organization\": \"AG-1\", \"roles\": [\"BROKER\"], \"enabled\": false}", admin,
                        "TENANT_ADMIN")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.organization").value("AG-1"))
                .andExpect(jsonPath("$.roles").value(contains("BROKER", "PLATFORM_ADMIN")))
                .andExpect(jsonPath("$.enabled").value(false));
        assertThat(TenantContext.callAs(tenant, () -> org.attachment(agent))).contains("AG-1");
    }

    @Test
    void un_administrateur_ne_peut_ni_se_retirer_tenant_admin_ni_se_desactiver() throws Exception {
        updateAccess(admin, "{\"organization\": \"SIEGE\", \"roles\": [\"UNDERWRITER\"], \"enabled\": true}", admin,
                        "TENANT_ADMIN")
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("INVALID_STATE_TRANSITION"));
        updateAccess(admin, "{\"organization\": \"SIEGE\", \"roles\": [\"TENANT_ADMIN\"], \"enabled\": false}", admin,
                        "TENANT_ADMIN")
                .andExpect(status().isConflict());
        assertThat(directory.user(tenant, admin).orElseThrow().roles()).containsExactly("TENANT_ADMIN");
    }

    @Test
    void une_organisation_inconnue_est_refusee() throws Exception {
        updateAccess(agent, "{\"organization\": \"NULLE\", \"roles\": [\"UNDERWRITER\"], \"enabled\": true}", admin,
                        "TENANT_ADMIN")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors[0].pointer").value("/organization"));
    }

    @Test
    void me_rend_l_organisation_et_l_entite_legale() throws Exception {
        mvc.perform(get("/api/v1/me").with(as(admin, "TENANT_ADMIN", "offline_access")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.username").value(admin))
                .andExpect(jsonPath("$.roles").value(contains("TENANT_ADMIN")))
                .andExpect(jsonPath("$.organization.code").value("SIEGE"))
                .andExpect(jsonPath("$.organization.kind").value("HEAD_OFFICE"))
                .andExpect(jsonPath("$.legalEntity.code").value("DIST"))
                .andExpect(jsonPath("$.legalEntity.role").value("DISTRIBUTOR"));
        mvc.perform(get("/api/v1/me").with(as(agent, "UNDERWRITER")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.organization").doesNotExist());
    }

    @Test
    void seul_tenant_admin_gere_les_utilisateurs() throws Exception {
        mvc.perform(get("/api/v1/users").with(as(agent, "UNDERWRITER"))).andExpect(status().isForbidden());
        updateAccess(agent, "{\"organization\": \"SIEGE\", \"roles\": [\"TENANT_ADMIN\"], \"enabled\": true}", agent,
                        "UNDERWRITER")
                .andExpect(status().isForbidden());
    }
}
