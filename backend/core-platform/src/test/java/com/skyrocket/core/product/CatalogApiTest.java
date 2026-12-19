package com.skyrocket.core.product;

import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.nullValue;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import com.skyrocket.core.support.IntegrationTest;
import com.skyrocket.core.support.OwnerDatabase;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.JwtRequestPostProcessor;
import org.springframework.test.web.servlet.MockMvc;

class CatalogApiTest extends IntegrationTest {

    static final UUID TENANT_A = UUID.fromString("0193f6d0-0000-7000-8000-0000000000c1");
    static final UUID TENANT_B = UUID.fromString("0193f6d0-0000-7000-8000-0000000000c2");
    static final String PRODUCTS = "/api/v1/catalog/products";

    @Autowired
    MockMvc mvc;

    /** Après le démarrage du contexte, donc après les migrations ; idempotent. */
    @BeforeEach
    void seed() {
        OwnerDatabase.execute(
                """
                insert into org.tenant (id, code, name) values
                  ('%1$s', 'CAT-A', 'Catalogue A'), ('%2$s', 'CAT-B', 'Catalogue B')
                on conflict do nothing
                """.formatted(TENANT_A, TENANT_B),
                """
                insert into product.product (tenant_id, code, line_of_business, jurisdiction, name) values
                  ('%1$s', 'CAT-AUTO', 'AUTOMOBILE', 'GN', '{"fr": "Auto Particulier Guinée", "en": "Private Car Guinea"}'),
                  ('%1$s', 'CAT-MRH', 'HABITATION', 'GN', '{"fr": "Multirisque Habitation Guinée"}'),
                  ('%1$s', 'CAT-BROUILLON', 'AUTOMOBILE', 'GN', '{"fr": "Produit en conception"}'),
                  ('%2$s', 'CAT-AUTRE', 'AUTOMOBILE', 'SN', '{"fr": "Auto Sénégal"}')
                on conflict do nothing
                """.formatted(TENANT_A, TENANT_B),
                """
                insert into product.product_version (tenant_id, product_id, number, status, commercial_start, published_at)
                select p.tenant_id, p.id, v.number, v.status, v.commercial_start::date, v.published_at::timestamptz
                from product.product p
                join (values
                  ('CAT-AUTO', '0.9', 'PUBLISHED', '2027-09-01', '2027-08-20T09:30:00Z'),
                  ('CAT-AUTO', '0.10', 'PUBLISHED', '2027-10-01', '2027-09-20T09:30:00Z'),
                  ('CAT-AUTO', '0.11', 'DRAFT', null, null),
                  ('CAT-MRH', '1.0', 'PUBLISHED', '2027-09-01', '2027-08-20T09:30:00Z'),
                  ('CAT-BROUILLON', '0.1', 'DRAFT', null, null),
                  ('CAT-AUTRE', '0.1', 'PUBLISHED', '2027-09-01', '2027-08-20T09:30:00Z')
                ) as v (code, number, status, commercial_start, published_at) on v.code = p.code
                on conflict do nothing
                """);
    }

    static JwtRequestPostProcessor userOf(UUID tenant) {
        return jwt().jwt(token -> token.claim("tenant_id", tenant.toString()));
    }

    @Test
    void le_catalogue_ne_montre_que_les_produits_publies_du_locataire() throws Exception {
        mvc.perform(get(PRODUCTS).with(userOf(TENANT_A)))
                .andExpect(status().isOk())
                .andExpect(header().string("Content-Language", "fr"))
                .andExpect(jsonPath("$.items", hasSize(2)))
                .andExpect(jsonPath("$.items[0].code").value("CAT-AUTO"))
                .andExpect(jsonPath("$.items[0].name").value("Auto Particulier Guinée"))
                .andExpect(jsonPath("$.items[0].lineOfBusiness").value("AUTOMOBILE"))
                .andExpect(jsonPath("$.items[0].jurisdiction").value("GN"))
                // 0.10 est plus récente que 0.9 ; le brouillon 0.11 n'est pas au catalogue.
                .andExpect(jsonPath("$.items[0].currentVersion.number").value("0.10"))
                .andExpect(jsonPath("$.items[0].currentVersion.status").value("PUBLISHED"))
                .andExpect(jsonPath("$.items[0].currentVersion.commercialStart").value("2027-10-01"))
                .andExpect(jsonPath("$.items[0]._links.version.href").value(PRODUCTS + "/CAT-AUTO/versions/0.10"))
                .andExpect(jsonPath("$.items[1].code").value("CAT-MRH"))
                .andExpect(jsonPath("$.nextCursor").value(nullValue()))
                .andExpect(jsonPath("$._links.self.href").value(PRODUCTS));
    }

    @Test
    void le_nom_suit_la_langue_demandee() throws Exception {
        mvc.perform(get(PRODUCTS).with(userOf(TENANT_A)).header("Accept-Language", "en-US,en;q=0.9"))
                .andExpect(status().isOk())
                .andExpect(header().string("Content-Language", "en"))
                .andExpect(jsonPath("$.items[0].name").value("Private Car Guinea"))
                // Sans libellé anglais, le libellé français est servi.
                .andExpect(jsonPath("$.items[1].name").value("Multirisque Habitation Guinée"));

        mvc.perform(get(PRODUCTS).with(userOf(TENANT_A)).header("Accept-Language", "pu"))
                .andExpect(status().isOk())
                .andExpect(header().string("Content-Language", "fr"))
                .andExpect(jsonPath("$.items[0].name").value("Auto Particulier Guinée"));
    }

    @Test
    void le_catalogue_se_parcourt_page_par_page() throws Exception {
        String first = mvc.perform(get(PRODUCTS).with(userOf(TENANT_A)).param("limit", "1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items", hasSize(1)))
                .andExpect(jsonPath("$.items[0].code").value("CAT-AUTO"))
                .andReturn()
                .getResponse()
                .getContentAsString(StandardCharsets.UTF_8);
        String cursor = JsonPath.read(first, "$.nextCursor");

        mvc.perform(get(PRODUCTS).with(userOf(TENANT_A)).param("limit", "1").param("cursor", cursor))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items", hasSize(1)))
                .andExpect(jsonPath("$.items[0].code").value("CAT-MRH"))
                .andExpect(jsonPath("$.nextCursor").value(nullValue()));

        mvc.perform(get(PRODUCTS).with(userOf(TENANT_A)).param("limit", "500"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors[0].pointer").value("/limit"));
    }

    @Test
    void une_version_publiee_se_lit_avec_ses_liens() throws Exception {
        mvc.perform(get(PRODUCTS + "/CAT-AUTO/versions/0.9").with(userOf(TENANT_A)).header("Accept-Language", "en"))
                .andExpect(status().isOk())
                .andExpect(header().string("Content-Language", "en"))
                .andExpect(jsonPath("$.productCode").value("CAT-AUTO"))
                .andExpect(jsonPath("$.productName").value("Private Car Guinea"))
                .andExpect(jsonPath("$.lineOfBusiness").value("AUTOMOBILE"))
                .andExpect(jsonPath("$.jurisdiction").value("GN"))
                .andExpect(jsonPath("$.number").value("0.9"))
                .andExpect(jsonPath("$.status").value("PUBLISHED"))
                .andExpect(jsonPath("$.commercialStart").value("2027-09-01"))
                .andExpect(jsonPath("$.publishedAt").value("2027-08-20T09:30:00Z"))
                .andExpect(jsonPath("$._links.self.href").value(PRODUCTS + "/CAT-AUTO/versions/0.9"))
                .andExpect(jsonPath("$._links.catalog.href").value(PRODUCTS));
    }

    @Test
    void une_version_jamais_publiee_ou_d_un_autre_locataire_est_introuvable() throws Exception {
        for (String path : new String[] {"/CAT-AUTO/versions/0.11", "/CAT-AUTRE/versions/0.1", "/CAT-AUTO/versions/9.9"}) {
            mvc.perform(get(PRODUCTS + path).with(userOf(TENANT_A)))
                    .andExpect(status().isNotFound())
                    .andExpect(jsonPath("$.code").value("RESOURCE_NOT_FOUND"));
        }
    }

    @Test
    void un_jeton_sans_locataire_valide_est_refuse() throws Exception {
        mvc.perform(get(PRODUCTS).with(jwt()))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("TENANT_CONTEXT_MISSING"));
        mvc.perform(get(PRODUCTS).with(jwt().jwt(token -> token.claim("tenant_id", "abc"))))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("TENANT_CONTEXT_MISSING"));
        mvc.perform(get(PRODUCTS + "/CAT-AUTO/versions/0.9").with(jwt()))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("TENANT_CONTEXT_MISSING"));
    }
}
