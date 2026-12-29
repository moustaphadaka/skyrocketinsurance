package com.skyrocket.core.common.security.agent;

import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.skyrocket.core.support.IntegrationTest;
import com.skyrocket.core.support.OwnerDatabase;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.JwtRequestPostProcessor;
import org.springframework.test.web.servlet.MockMvc;

/** Un jeton d'agent IA (azp connu) ne vaut que pour les opérations read et low des contrats (§9.7, §9.8). */
class AgentAccessTest extends IntegrationTest {

    @Autowired
    MockMvc mvc;

    UUID tenant;

    @BeforeEach
    void tenant() {
        tenant = UUID.randomUUID();
        String code = "AGT-" + tenant.toString().substring(0, 8).toUpperCase(Locale.ROOT);
        OwnerDatabase.execute(
                "insert into org.tenant (id, code, name) values ('%s', '%s', 'Assureur %s')".formatted(tenant, code, code));
    }

    JwtRequestPostProcessor token(String azp) {
        return jwt().jwt(token -> token.subject("sub-agent")
                .claim("azp", azp)
                .claim("preferred_username", "agent")
                .claim("tenant_id", tenant.toString())
                .claim("realm_access", Map.of("roles", List.of("UNDERWRITER"))));
    }

    @Test
    void un_agent_lit_le_catalogue() throws Exception {
        mvc.perform(get("/api/v1/catalog/products").with(token("skyrocket-mcp"))).andExpect(status().isOk());
    }

    @Test
    void un_agent_ne_peut_pas_emettre_un_devis() throws Exception {
        mvc.perform(post("/api/v1/quotes/" + UUID.randomUUID() + "/issue")
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .header("If-Match", "\"1\"")
                        .with(token("skyrocket-mcp")))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("AGENT_ACTION_NOT_ALLOWED"))
                .andExpect(jsonPath("$.remediation[0].action").value("ASK_A_HUMAN"))
                .andExpect(jsonPath("$.detail").value(org.hamcrest.Matchers.containsString("issueQuote")));
    }

    @Test
    void un_agent_arrete_est_refuse() throws Exception {
        mvc.perform(get("/api/v1/catalog/products").with(token("skyrocket-mcp-arrete")))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("AGENT_DISABLED"));
    }

    @Test
    void un_chemin_inconnu_est_refuse_a_un_agent() throws Exception {
        mvc.perform(get("/api/v1/inconnu").with(token("skyrocket-mcp")))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("AGENT_ACTION_NOT_ALLOWED"));
    }

    @Test
    void le_back_office_n_est_pas_concerne() throws Exception {
        mvc.perform(post("/api/v1/quotes/" + UUID.randomUUID() + "/issue")
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .header("If-Match", "\"1\"")
                        .with(token("skyrocket-backoffice")))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("RESOURCE_NOT_FOUND"));
    }
}
