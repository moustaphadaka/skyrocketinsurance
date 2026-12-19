package com.skyrocket.core.referential;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.notNullValue;
import static org.hamcrest.Matchers.nullValue;
import static org.hamcrest.Matchers.startsWith;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import com.skyrocket.core.support.IntegrationTest;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.web.servlet.MockMvc;

class GlossaryApiTest extends IntegrationTest {

    @Autowired
    MockMvc mvc;

    @Test
    void le_glossaire_est_public_et_reprend_l_annexe_a() throws Exception {
        mvc.perform(get("/api/v1/glossary"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[?(@.apiTerm == 'quote')].labels.fr").value("Devis"))
                .andExpect(jsonPath("$.items[?(@.apiTerm == 'quote')].labels.en").value("Quote"))
                .andExpect(jsonPath("$.items[?(@.apiTerm == 'policyholder')].remark")
                        .value("À ne pas confondre avec l'agent souscripteur (underwriter)"))
                .andExpect(jsonPath("$.items[0].apiTerm").value("product"))
                .andExpect(jsonPath("$.nextCursor").value(nullValue()))
                .andExpect(jsonPath("$._links.self.href").value("/api/v1/glossary"));
    }

    @Test
    void le_glossaire_se_parcourt_page_par_page() throws Exception {
        String all = mvc.perform(get("/api/v1/glossary")).andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        List<String> terms = JsonPath.read(all, "$.items[*].apiTerm");
        assertThat(terms).hasSizeGreaterThan(60).doesNotHaveDuplicates();

        String first = mvc.perform(get("/api/v1/glossary").param("limit", "10"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items", hasSize(10)))
                .andExpect(jsonPath("$.nextCursor").value(notNullValue()))
                .andExpect(jsonPath("$._links.next.href").value(startsWith("/api/v1/glossary?cursor=")))
                .andReturn()
                .getResponse()
                .getContentAsString(StandardCharsets.UTF_8);
        String cursor = JsonPath.read(first, "$.nextCursor");

        mvc.perform(get("/api/v1/glossary").param("limit", "10").param("cursor", cursor))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].apiTerm").value(terms.get(10)))
                .andExpect(jsonPath("$.items", hasSize(10)));
    }

    @Test
    void une_limite_hors_bornes_est_refusee() throws Exception {
        for (String limit : List.of("0", "1000", "-3")) {
            mvc.perform(get("/api/v1/glossary").param("limit", limit))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
                    .andExpect(jsonPath("$.errors[0].pointer").value("/limit"))
                    .andExpect(jsonPath("$.errors[0].code").value("OUT_OF_RANGE"));
        }
    }

    @Test
    void un_curseur_illisible_est_refuse() throws Exception {
        String notANumber = Base64.getUrlEncoder().withoutPadding().encodeToString("abc".getBytes(StandardCharsets.UTF_8));
        for (String cursor : List.of("%%%", notANumber)) {
            mvc.perform(get("/api/v1/glossary").param("cursor", cursor))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
                    .andExpect(jsonPath("$.errors[0].pointer").value("/cursor"))
                    .andExpect(jsonPath("$.errors[0].code").value("INVALID_CURSOR"));
        }
    }

    @Test
    void une_limite_qui_n_est_pas_un_nombre_est_refusee() throws Exception {
        mvc.perform(get("/api/v1/glossary").param("limit", "beaucoup"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
    }
}
