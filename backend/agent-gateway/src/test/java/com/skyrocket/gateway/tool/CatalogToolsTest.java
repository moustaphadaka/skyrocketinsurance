package com.skyrocket.gateway.tool;

import static org.assertj.core.api.Assertions.assertThat;

import com.skyrocket.gateway.support.GatewayTest;
import io.modelcontextprotocol.spec.McpSchema;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** Outils du catalogue : chercher un produit, lire son offre de vente. */
class CatalogToolsTest extends GatewayTest {

    static final String PRODUCTS = """
            {"items": [{"code": "AUTO-PART-GN", "name": "Auto Particulier Guinée", "lineOfBusiness": "AUTOMOBILE",
                        "jurisdiction": "GN",
                        "currentVersion": {"number": "0.1", "status": "PUBLISHED", "commercialStart": "2027-09-01"},
                        "_links": {"version": {"href": "/api/v1/catalog/products/AUTO-PART-GN/versions/0.1"}}}],
             "nextCursor": null, "_links": {"self": {"href": "/api/v1/catalog/products"}}}""";

    static final String OFFER = """
            {"productCode": "AUTO-PART-GN", "productName": "Auto Particulier Guinée", "versionNumber": "0.1",
             "jurisdiction": "GN", "currency": "GNF",
             "plans": [
               {"code": "TIERS", "name": "Tiers", "coverages": [
                 {"code": "RC", "name": "Responsabilité civile", "included": true, "mandatoryByLaw": true}]},
               {"code": "TOUS_RISQUES", "name": "Tous risques", "coverages": [
                 {"code": "RC", "name": "Responsabilité civile", "included": true, "mandatoryByLaw": true},
                 {"code": "VOL", "name": "Vol", "included": false, "mandatoryByLaw": false}]}],
             "variables": [{"code": "zone", "label": "Zone de circulation", "type": "TEXT", "values": ["CONAKRY"],
                            "adjustment": false}],
             "questionnaire": {"steps": [{"code": "VEHICULE", "title": "Le véhicule", "purpose": "RISK"}],
                               "questions": [{"code": "zone", "step": "VEHICULE", "type": "TEXT", "label": "Zone",
                                              "required": true, "contractual": true, "variable": "zone"}]},
             "_links": {"self": {"href": "/api/v1/catalog/products/AUTO-PART-GN/versions/0.1/offer"}}}""";

    @Test
    void les_outils_du_catalogue_sont_annonces_avec_leur_risque() {
        try (var mcp = mcp()) {
            List<McpSchema.Tool> tools = mcp.listTools().tools();

            McpSchema.Tool search = tools.stream()
                    .filter(tool -> tool.name().equals("search_products"))
                    .findFirst()
                    .orElseThrow();
            assertThat(search.annotations().readOnlyHint()).isTrue();
            assertThat(search.annotations().destructiveHint()).isFalse();
            assertThat(search.annotations().idempotentHint()).isTrue();
            assertThat(search.annotations().openWorldHint()).isFalse();
            assertThat(search.meta())
                    .containsEntry("com.skyrocket/risk", "read")
                    .containsEntry("com.skyrocket/requiresApproval", false)
                    .containsEntry("com.skyrocket/operationId", "listCatalogProducts");
            assertThat(tools)
                    .extracting(tool -> tool.meta().get("com.skyrocket/risk"))
                    .allSatisfy(risk -> assertThat(risk).isIn("read", "low"));
        }
    }

    @Test
    void search_products_appelle_le_coeur_avec_le_jeton_de_l_appelant() {
        CORE.on("GET", "/api/v1/catalog/products", 200, PRODUCTS);

        McpSchema.CallToolResult result;
        try (var mcp = mcp()) {
            result = mcp.call("search_products", Map.of());
        }

        assertThat(result.isError()).isNotEqualTo(Boolean.TRUE);
        assertThat(CORE.last().header("Authorization")).isEqualTo("Bearer " + token);
        assertThat(CORE.last().header("X-Agent-Tool")).isEqualTo("search_products");
        assertThat(CORE.last().header("Accept-Language")).isEqualTo("fr");
        assertThat(summary(result)).isEqualTo("1 produit publié : Auto Particulier Guinée (AUTO-PART-GN, version 0.1).");
        assertThat(structured(result).path("products").get(0).path("code").asString()).isEqualTo("AUTO-PART-GN");
    }

    @Test
    void search_products_filtre_sur_le_nom_sans_accents() {
        CORE.on("GET", "/api/v1/catalog/products", 200, PRODUCTS);

        try (var mcp = mcp()) {
            assertThat(summary(mcp.call("search_products", Map.of("query", "guinee")))).startsWith("1 produit publié");
            assertThat(summary(mcp.call("search_products", Map.of("query", "habitation"))))
                    .isEqualTo("Aucun produit publié ne correspond à « habitation ».");
        }
    }

    @Test
    void get_product_details_rend_formules_garanties_et_questions() {
        CORE.on("GET", "/api/v1/catalog/products/AUTO-PART-GN/versions/0.1/offer", 200, OFFER);

        McpSchema.CallToolResult result;
        try (var mcp = mcp()) {
            result = mcp.call("get_product_details", Map.of("productCode", "AUTO-PART-GN", "version", "0.1"));
        }

        assertThat(summary(result)).contains("Tiers").contains("Tous risques").contains("Responsabilité civile");
        assertThat(structured(result).has("plans")).isTrue();
        assertThat(structured(result).path("coverages").size()).isEqualTo(2);
        assertThat(structured(result).has("questionnaire")).isTrue();
        assertThat(CORE.last().header("X-Agent-Tool")).isEqualTo("get_product_details");
    }

    @Test
    void sans_version_la_version_publiee_est_lue() {
        CORE.on("GET", "/api/v1/catalog/products", 200, PRODUCTS);
        CORE.on("GET", "/api/v1/catalog/products/AUTO-PART-GN/versions/0.1/offer", 200, OFFER);

        try (var mcp = mcp()) {
            assertThat(summary(mcp.call("get_product_details", Map.of("productCode", "AUTO-PART-GN"))))
                    .contains("version 0.1");
        }
    }
}
