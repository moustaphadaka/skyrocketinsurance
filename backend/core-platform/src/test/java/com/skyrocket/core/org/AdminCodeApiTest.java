package com.skyrocket.core.org;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.skyrocket.core.support.IntegrationTest;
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

/** API du code personnel de validation : /me/validation-code et remise à zéro par un autre administrateur. */
class AdminCodeApiTest extends IntegrationTest {

    static final String CODE = "48213907";
    static final String OTHER = "61537204";

    @Autowired
    MockMvc mvc;

    UUID tenant;

    @BeforeEach
    void tenant() {
        tenant = OrgFixtures.tenant();
    }

    JwtRequestPostProcessor as(String username, String... roles) {
        return jwt().jwt(token -> token.subject("sub-" + username)
                .claim("preferred_username", username)
                .claim("tenant_id", tenant.toString())
                .claim("realm_access", Map.of("roles", List.of(roles))));
    }

    ResultActions define(String username, String json) throws Exception {
        return mvc.perform(put("/api/v1/me/validation-code").with(as(username, "TENANT_ADMIN"))
                .contentType(MediaType.APPLICATION_JSON).content(json));
    }

    @Test
    void l_administrateur_definit_puis_change_son_code() throws Exception {
        mvc.perform(get("/api/v1/me/validation-code").with(as("awa", "TENANT_ADMIN")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.defined").value(false))
                .andExpect(jsonPath("$.updatedAt").doesNotExist());

        define("awa", "{\"code\": \"" + CODE + "\"}")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.defined").value(true));
        mvc.perform(get("/api/v1/me/validation-code").with(as("awa", "TENANT_ADMIN")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.defined").value(true))
                .andExpect(jsonPath("$.updatedAt").exists())
                .andExpect(jsonPath("$.lockedUntil").doesNotExist());

        define("awa", "{\"code\": \"" + OTHER + "\", \"currentCode\": \"" + CODE + "\"}")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.defined").value(true));
    }

    @Test
    void un_code_actuel_faux_rend_les_essais_restants() throws Exception {
        define("awa", "{\"code\": \"" + CODE + "\"}").andExpect(status().isOk());

        String body = define("awa", "{\"code\": \"" + OTHER + "\", \"currentCode\": \"11112222\"}")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors[0].pointer").value("/currentCode"))
                .andExpect(jsonPath("$.errors[0].code").value("INVALID_CODE"))
                .andReturn().getResponse().getContentAsString();

        assertThat(body).doesNotContain("11112222").doesNotContain(OTHER).doesNotContain(CODE);
    }

    @Test
    void la_remise_a_zero_par_un_autre_administrateur_rend_204_mais_pas_pour_soi() throws Exception {
        define("awa", "{\"code\": \"" + CODE + "\"}").andExpect(status().isOk());

        mvc.perform(delete("/api/v1/users/awa/validation-code").with(as("awa", "TENANT_ADMIN")))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("SEPARATION_OF_DUTIES"));
        mvc.perform(delete("/api/v1/users/awa/validation-code").with(as("binta", "TENANT_ADMIN")))
                .andExpect(status().isNoContent());
        mvc.perform(get("/api/v1/me/validation-code").with(as("awa", "TENANT_ADMIN")))
                .andExpect(jsonPath("$.defined").value(false));
        mvc.perform(delete("/api/v1/users/awa/validation-code").with(as("binta", "TENANT_ADMIN")))
                .andExpect(status().isNotFound());
    }

    @Test
    void un_souscripteur_n_a_pas_de_code() throws Exception {
        mvc.perform(get("/api/v1/me/validation-code").with(as("agent", "UNDERWRITER")))
                .andExpect(status().isForbidden());
        mvc.perform(put("/api/v1/me/validation-code").with(as("agent", "UNDERWRITER"))
                        .contentType(MediaType.APPLICATION_JSON).content("{\"code\": \"" + CODE + "\"}"))
                .andExpect(status().isForbidden());
        mvc.perform(delete("/api/v1/users/awa/validation-code").with(as("agent", "UNDERWRITER")))
                .andExpect(status().isForbidden());
    }
}
