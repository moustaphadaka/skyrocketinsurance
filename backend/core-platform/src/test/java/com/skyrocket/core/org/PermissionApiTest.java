package com.skyrocket.core.org;

import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.skyrocket.core.support.InMemoryIdentityDirectory;
import com.skyrocket.core.support.IntegrationTest;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.JwtRequestPostProcessor;
import org.springframework.test.web.servlet.MockMvc;

/** API « puis-je ? » et délégation du profil courant. */
class PermissionApiTest extends IntegrationTest {

    @Autowired
    MockMvc mvc;

    @Autowired
    OrgRepository org;

    @Autowired
    DelegationRepository delegations;

    @Autowired
    InMemoryIdentityDirectory directory;

    PermissionFixture fixture;

    @BeforeEach
    void fixture() {
        fixture = new PermissionFixture(org, delegations);
        directory.put(fixture.tenant, new DirectoryUser(fixture.user("agent"), "Alpha", "Agent", "a@exemple.gn", true,
                Set.of("UNDERWRITER")));
    }

    JwtRequestPostProcessor as(String user, String... roles) {
        return jwt().jwt(token -> token.subject("sub-" + user)
                .claim("preferred_username", fixture.user(user))
                .claim("tenant_id", fixture.tenant.toString())
                .claim("realm_access", Map.of("roles", List.of(roles))));
    }

    @Test
    void l_appelant_verifie_pour_lui_meme() throws Exception {
        mvc.perform(get("/api/v1/permissions/check")
                        .param("action", "ISSUE").param("product", "AUTO-PART-GN").param("value", "350000000")
                        .header("Accept-Language", "fr")
                        .with(as("agent", "UNDERWRITER")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.allowed").value(false))
                .andExpect(jsonPath("$.source").value("ORGANIZATION"))
                .andExpect(jsonPath("$.limit").value("300000000"))
                .andExpect(jsonPath("$.user").value(fixture.user("agent")))
                .andExpect(jsonPath("$.date").value(PermissionFixture.TODAY.toString()))
                .andExpect(jsonPath("$.reason").value(containsString("organisation AG-1")));
    }

    @Test
    void un_administrateur_verifie_pour_un_autre_utilisateur() throws Exception {
        mvc.perform(get("/api/v1/permissions/check")
                        .param("action", "ISSUE").param("product", "AUTO-PART-GN").param("value", "250000000")
                        .param("user", fixture.user("agent"))
                        .with(as("admin", "TENANT_ADMIN")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.allowed").value(true))
                .andExpect(jsonPath("$.user").value(fixture.user("agent")))
                .andExpect(jsonPath("$.limit").value("300000000"));
        mvc.perform(get("/api/v1/permissions/check")
                        .param("action", "QUOTE").param("product", "AUTO-PART-GN").param("user", "absent-du-locataire")
                        .with(as("admin", "TENANT_ADMIN")))
                .andExpect(status().isNotFound());
    }

    @Test
    void un_non_administrateur_ne_peut_pas_verifier_pour_un_autre() throws Exception {
        mvc.perform(get("/api/v1/permissions/check")
                        .param("action", "QUOTE").param("product", "AUTO-PART-GN").param("user", fixture.user("admin"))
                        .with(as("agent", "UNDERWRITER")))
                .andExpect(status().isForbidden());
    }

    @Test
    void une_action_inconnue_rend_400() throws Exception {
        mvc.perform(get("/api/v1/permissions/check")
                        .param("action", "FLY").param("product", "auto")
                        .with(as("agent", "UNDERWRITER")))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors[*].pointer").value(contains("/action", "/product")));
        mvc.perform(get("/api/v1/permissions/check")
                        .param("action", "ISSUE").param("product", "AUTO-PART-GN")
                        .with(as("agent", "UNDERWRITER")))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors[0].pointer").value("/value"));
    }

    @Test
    void me_rend_la_delegation_en_vigueur_et_sa_source() throws Exception {
        mvc.perform(get("/api/v1/me").with(as("agent", "UNDERWRITER")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.delegation.source").value("ORGANIZATION"))
                .andExpect(jsonPath("$.delegation.holder").value("AG-1"))
                .andExpect(jsonPath("$.delegation.validFrom").value(PermissionFixture.TODAY.toString()))
                .andExpect(jsonPath("$.delegation.powers.maxSumInsured").value("300000000"))
                .andExpect(jsonPath("$.delegation.powers.canIssue").value(true));
        mvc.perform(get("/api/v1/me").with(as("agent2", "UNDERWRITER")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.delegation").doesNotExist());
    }
}
