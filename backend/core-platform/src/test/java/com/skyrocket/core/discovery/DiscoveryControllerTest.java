package com.skyrocket.core.discovery;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.endsWith;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.web.servlet.MockMvc;

@SpringBootTest
@AutoConfigureMockMvc
class DiscoveryControllerTest {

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
                .andExpect(content().string(containsString("http://localhost:8080/openapi/all.json")));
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
