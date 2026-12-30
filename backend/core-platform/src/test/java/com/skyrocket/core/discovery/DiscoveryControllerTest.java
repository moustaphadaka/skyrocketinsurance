package com.skyrocket.core.discovery;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.endsWith;
import static org.hamcrest.Matchers.not;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.skyrocket.core.support.IntegrationTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.web.servlet.MockMvc;

class DiscoveryControllerTest extends IntegrationTest {

    @Autowired
    MockMvc mvc;

    @Test
    void publie_le_catalogue_des_apis_au_format_linkset() throws Exception {
        mvc.perform(get("/.well-known/api-catalog"))
                .andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith("application/linkset+json"))
                .andExpect(jsonPath("$.linkset[0].anchor").value("http://localhost:8080/api/v1"))
                .andExpect(jsonPath("$.linkset[0].service-desc[0].href").value("http://localhost:8080/openapi/all.json"))
                .andExpect(jsonPath("$.linkset[0].service-desc[0].type").value("application/vnd.oai.openapi+json"))
                .andExpect(jsonPath("$.linkset[0].service-doc[0].href").value("http://localhost:8080/llms.txt"));
    }

    @Test
    void le_catalogue_des_apis_annonce_les_workflows_arazzo() throws Exception {
        mvc.perform(get("/.well-known/api-catalog"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.linkset[0].service-desc[?(@.href == 'http://localhost:8080/arazzo/souscription-auto.arazzo.yaml')].type")
                        .value("application/vnd.oai.workflows+yaml"))
                .andExpect(jsonPath("$.linkset[0].service-desc[?(@.href == 'http://localhost:8080/arazzo/transmission-courtier.arazzo.yaml')]")
                        .isNotEmpty())
                .andExpect(jsonPath("$.linkset[0].service-desc[?(@.href == 'http://localhost:8080/arazzo/gestion-contrat.arazzo.yaml')]")
                        .isNotEmpty())
                .andExpect(jsonPath("$.linkset[0].service-desc[?(@.href == 'http://localhost:8080/arazzo/quittancement.arazzo.yaml')]")
                        .isNotEmpty())
                .andExpect(jsonPath("$.linkset[0].service-desc[?(@.href == 'http://localhost:8080/arazzo/renouvellement.arazzo.yaml')]")
                        .isNotEmpty());
    }

    @Test
    void sert_le_catalogue_des_workflows() throws Exception {
        mvc.perform(get("/arazzo"))
                .andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith("application/json"))
                .andExpect(jsonPath("$.items[0].name").value("gestion-contrat.arazzo.yaml"))
                .andExpect(jsonPath("$.items[0].title").value("Gestion d'un contrat émis"))
                .andExpect(jsonPath("$.items[0].workflows[0].workflowId").value("suspendreContrat"))
                .andExpect(jsonPath("$.items[0].workflows[0].agentRisk").value("high"))
                .andExpect(jsonPath("$.items[0].workflows[0].actors[1]").value("TENANT_ADMIN"))
                .andExpect(jsonPath("$.items[0].workflows[2].workflowId").value("resilierContrat"))
                .andExpect(jsonPath("$.items[0].workflows[3].workflowId").value("annulerContrat"))
                .andExpect(jsonPath("$.items[0].workflows[3].agentRisk").value("high"))
                .andExpect(jsonPath("$.items[0].workflows[4].workflowId").value("delivrerDuplicata"))
                .andExpect(jsonPath("$.items[0].workflows[4].agentRisk").value("low"))
                .andExpect(jsonPath("$.items[0].workflows[5].workflowId").value("modifierContrat"))
                .andExpect(jsonPath("$.items[0].workflows[5].agentRisk").value("high"))
                .andExpect(jsonPath("$.items[0].workflows[5].actors[0]").value("UNDERWRITER"))
                .andExpect(jsonPath("$.items[0].workflows[5].actors[1]").value("TENANT_ADMIN"))
                .andExpect(jsonPath("$.items[1].name").value("quittancement.arazzo.yaml"))
                .andExpect(jsonPath("$.items[1].title").value("Quittancement d'un contrat"))
                .andExpect(jsonPath("$.items[1].workflows[0].workflowId").value("encaisserEcheance"))
                .andExpect(jsonPath("$.items[1].workflows[0].agentRisk").value("high"))
                .andExpect(jsonPath("$.items[1].workflows[0].actors[0]").value("UNDERWRITER"))
                .andExpect(jsonPath("$.items[1].workflows[0].actors[1]").value("TENANT_ADMIN"))
                .andExpect(jsonPath("$.items[1].workflows[1].workflowId").value("rembourserAssure"))
                .andExpect(jsonPath("$.items[1].workflows[1].agentRisk").value("high"))
                .andExpect(jsonPath("$.items[1].workflows[1].actors[0]").value("TENANT_ADMIN"))
                .andExpect(jsonPath("$.items[2].name").value("renouvellement.arazzo.yaml"))
                .andExpect(jsonPath("$.items[2].title").value("Renouvellement d'un contrat"))
                .andExpect(jsonPath("$.items[2].workflows[0].workflowId").value("renouvelerContrat"))
                .andExpect(jsonPath("$.items[2].workflows[0].agentRisk").value("low"))
                .andExpect(jsonPath("$.items[2].workflows[0].actors[0]").value("UNDERWRITER"))
                .andExpect(jsonPath("$.items[2].workflows[0].actors[1]").value("TENANT_ADMIN"))
                .andExpect(jsonPath("$.items[2].workflows[1].workflowId").value("nePasRenouveler"))
                .andExpect(jsonPath("$.items[2].workflows[1].agentRisk").value("high"))
                .andExpect(jsonPath("$.items[3].name").value("souscription-auto.arazzo.yaml"))
                .andExpect(jsonPath("$.items[3].title").value("Souscription Auto Particulier"))
                .andExpect(jsonPath("$.items[3].href").value("http://localhost:8080/arazzo/souscription-auto.arazzo.yaml"))
                .andExpect(jsonPath("$.items[3].workflows[0].workflowId").value("preparerDevisAuto"))
                .andExpect(jsonPath("$.items[3].workflows[0].agentRisk").value("low"))
                .andExpect(jsonPath("$.items[3].workflows[0].actors[1]").value("BROKER"))
                .andExpect(jsonPath("$.items[3].workflows[0].mcpPrompt").value("souscrire_assurance_auto"))
                .andExpect(jsonPath("$.items[3].workflows[3].agentRisk").value("critical"))
                .andExpect(jsonPath("$.items[4].name").value("transmission-courtier.arazzo.yaml"));
    }

    @Test
    void sert_un_document_arazzo() throws Exception {
        mvc.perform(get("/arazzo/souscription-auto.arazzo.yaml"))
                .andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith("application/vnd.oai.workflows+yaml"))
                .andExpect(content().string(containsString("arazzo: 1.0.1")))
                .andExpect(content().string(containsString("workflowId: preparerDevisAuto")));
    }

    @Test
    void refuse_un_nom_hors_du_dossier_des_workflows() throws Exception {
        for (String name : new String[] {"inconnu.arazzo.yaml", "souscription-auto.yaml", "SOUSCRIPTION-AUTO.arazzo.yaml"}) {
            mvc.perform(get("/arazzo/" + name))
                    .andExpect(status().isNotFound())
                    .andExpect(content().contentTypeCompatibleWith("application/problem+json"))
                    .andExpect(jsonPath("$.code").value("RESOURCE_NOT_FOUND"));
        }
        mvc.perform(get("/arazzo/..%2Fopenapi%2Fparty.yaml"))
                .andExpect(status().is4xxClientError())
                .andExpect(content().string(not(containsString("openapi: 3.1.0"))));
    }

    @Test
    void indique_ou_obtenir_un_jeton() throws Exception {
        mvc.perform(get("/.well-known/oauth-protected-resource"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.resource").value("http://localhost:8080"))
                .andExpect(jsonPath("$.authorization_servers[0]").value("http://localhost:8180/realms/skyrocket"))
                .andExpect(jsonPath("$.bearer_methods_supported[0]").value("header"));
    }

    @Test
    void presente_la_plateforme_aux_modeles() throws Exception {
        mvc.perform(get("/llms.txt"))
                .andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith("text/markdown"))
                .andExpect(content().string(containsString("/api/v1/catalog/products")))
                .andExpect(content().string(containsString("http://localhost:8080/openapi/all.json")))
                .andExpect(content().string(containsString("Serveur MCP : http://localhost:8081/mcp")))
                .andExpect(content().string(containsString("http://localhost:8080/arazzo/souscription-auto.arazzo.yaml")));
    }

    @Test
    void sert_le_contrat_d_un_module() throws Exception {
        mvc.perform(get("/openapi/catalog.json"))
                .andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith("application/vnd.oai.openapi+json"))
                .andExpect(jsonPath("$.openapi").value("3.1.0"))
                .andExpect(jsonPath("$.paths['/api/v1/catalog/products'].get.operationId").value("listCatalogProducts"));
    }

    @Test
    void sert_le_contrat_agrege() throws Exception {
        mvc.perform(get("/openapi/all.json"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.paths['/api/v1/glossary'].get.operationId").value("listGlossaryTerms"))
                .andExpect(jsonPath("$.paths['/api/v1/catalog/products'].get.security[0].bearerAuth").isArray())
                .andExpect(jsonPath("$.security").doesNotExist())
                .andExpect(jsonPath("$.components.schemas.Problem").exists());
    }

    @Test
    void un_module_inconnu_renvoie_un_probleme_404() throws Exception {
        mvc.perform(get("/openapi/inconnu.json"))
                .andExpect(status().isNotFound())
                .andExpect(content().contentTypeCompatibleWith("application/problem+json"))
                .andExpect(jsonPath("$.code").value("RESOURCE_NOT_FOUND"))
                .andExpect(jsonPath("$.type").value(endsWith("/problems/resource-not-found")));
    }
}
