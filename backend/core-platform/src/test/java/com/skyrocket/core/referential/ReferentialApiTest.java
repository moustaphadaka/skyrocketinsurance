package com.skyrocket.core.referential;

import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.nullValue;
import static org.hamcrest.Matchers.startsWith;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.skyrocket.core.support.IntegrationTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.web.servlet.MockMvc;

/** API publique des référentiels (§11.5) : listes, détail, éléments filtrés et paginés. */
class ReferentialApiTest extends IntegrationTest {

    private static final String ITEMS = "/api/v1/referentials/ADMIN_DIVISION/items";

    @Autowired
    MockMvc mvc;

    @Test
    void les_listes_sont_publiques_avec_leurs_portees() throws Exception {
        mvc.perform(get("/api/v1/referentials"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].code").value("ADMIN_DIVISION"))
                .andExpect(jsonPath("$.items[0].label").value("Découpage administratif"))
                .andExpect(jsonPath("$.items[0].hierarchical").value(true))
                .andExpect(jsonPath("$.items[0].scopes[0].jurisdiction").value("GN"))
                .andExpect(jsonPath("$.items[0].scopes[0].status").value("TO_VALIDATE"))
                .andExpect(jsonPath("$.items[0].scopes[0].itemCount").value(46))
                .andExpect(jsonPath("$.items[0]._links.self.href").value("/api/v1/referentials/ADMIN_DIVISION"))
                .andExpect(jsonPath("$._links.self.href").value("/api/v1/referentials"));
    }

    @Test
    void les_listes_sont_paginees_par_curseur() throws Exception {
        String next = mvc.perform(get("/api/v1/referentials").param("limit", "2"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[*].code", contains("ADMIN_DIVISION", "USAGE_CATEGORY")))
                .andExpect(jsonPath("$._links.next.href", startsWith("/api/v1/referentials?cursor=")))
                .andReturn().getResponse().getContentAsString();
        String cursor = com.jayway.jsonpath.JsonPath.read(next, "$.nextCursor");
        mvc.perform(get("/api/v1/referentials").param("limit", "2").param("cursor", cursor))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[*].code", contains("VEHICLE_KIND", "VEHICLE_MAKE")));
        mvc.perform(get("/api/v1/referentials").param("limit", "7"))
                .andExpect(jsonPath("$.items", hasSize(7)))
                .andExpect(jsonPath("$.nextCursor", nullValue()));
    }

    @Test
    void le_detail_d_une_liste_porte_ses_attributs_dans_la_langue_demandee() throws Exception {
        mvc.perform(get("/api/v1/referentials/VEHICLE_MODEL").header("Accept-Language", "en"))
                .andExpect(status().isOk())
                .andExpect(header().string("Content-Language", "en"))
                .andExpect(jsonPath("$.label").value("Vehicle models"))
                .andExpect(jsonPath("$.labels.fr").value("Modèles de véhicules"))
                .andExpect(jsonPath("$.parentList").value("VEHICLE_MAKE"))
                .andExpect(jsonPath("$.hierarchical").value(false))
                .andExpect(jsonPath("$.attributes[1].code").value("fiscalPower"))
                .andExpect(jsonPath("$.attributes[1].type").value("NUMBER"))
                .andExpect(jsonPath("$.attributes[1].label").value("Usual fiscal horsepower"))
                .andExpect(jsonPath("$.scopes", hasSize(0)));
    }

    @Test
    void une_liste_inconnue_donne_404() throws Exception {
        mvc.perform(get("/api/v1/referentials/INCONNUE")).andExpect(status().isNotFound());
        mvc.perform(get("/api/v1/referentials/INCONNUE/items").param("jurisdiction", "GN"))
                .andExpect(status().isNotFound());
    }

    @Test
    void les_elements_se_lisent_par_parent_ou_depuis_la_racine() throws Exception {
        mvc.perform(get(ITEMS).param("jurisdiction", "GN").param("roots", "true"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items", hasSize(8)))
                .andExpect(jsonPath("$.items[1].code").value("R-CONAKRY"))
                .andExpect(jsonPath("$.items[1].parent").value(nullValue()))
                .andExpect(jsonPath("$.items[1].attributes.level").value("REGION"));
        mvc.perform(get(ITEMS).param("jurisdiction", "GN").param("parent", "R-CONAKRY"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[*].label", contains("Kaloum", "Dixinn", "Matam", "Ratoma", "Matoto")))
                .andExpect(jsonPath("$.items[0].parent").value("R-CONAKRY"));
    }

    @Test
    void la_recherche_ignore_accents_et_casse() throws Exception {
        mvc.perform(get(ITEMS).param("jurisdiction", "GN").param("q", "nzere"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[*].label", contains("Nzérékoré", "Nzérékoré")));
    }

    @Test
    void les_elements_se_parcourent_page_par_page() throws Exception {
        mvc.perform(get(ITEMS).param("jurisdiction", "GN").param("limit", "20"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items", hasSize(20)))
                .andExpect(jsonPath("$._links.next.href", startsWith(ITEMS + "?cursor=")))
                .andExpect(jsonPath("$._links.next.href", containsString("jurisdiction=GN")));
    }

    @Test
    void une_juridiction_absente_ou_mal_formee_est_refusee() throws Exception {
        mvc.perform(get(ITEMS))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors[0].pointer").value("/query/jurisdiction"))
                .andExpect(jsonPath("$.errors[0].code").value("REQUIRED"));
        mvc.perform(get(ITEMS).param("jurisdiction", "guinee"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors[0].pointer").value("/query/jurisdiction"))
                .andExpect(jsonPath("$.errors[0].code").value("INVALID_FORMAT"));
    }

    @Test
    void une_juridiction_sans_elements_donne_une_page_vide() throws Exception {
        mvc.perform(get(ITEMS).param("jurisdiction", "SN"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items", hasSize(0)))
                .andExpect(jsonPath("$.nextCursor").value(nullValue()));
    }
}
