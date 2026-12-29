package com.skyrocket.gateway.resource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.skyrocket.gateway.support.GatewayTest;
import io.modelcontextprotocol.spec.McpError;
import io.modelcontextprotocol.spec.McpSchema;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

/** Ressources MCP : offre d'un produit, glossaire métier et règles d'une juridiction. */
class SkyrocketResourcesTest extends GatewayTest {

    static final String PRODUCTS = """
            {"items": [{"code": "AUTO-PART-GN", "name": "Auto Particulier Guinée", "lineOfBusiness": "MOTOR",
                        "jurisdiction": "GN", "currentVersion": {"number": "0.1", "commercialStart": "2027-01-01"}}],
             "_links": {"self": {"href": "/api/v1/catalog/products"}}}""";

    @Test
    void les_ressources_sont_annoncees_et_lues() {
        CORE.on("GET", "/api/v1/glossary", 200, """
                {"items": [{"apiTerm": "quote", "labels": {"fr": "devis", "en": "quote"}, "remark": null},
                           {"apiTerm": "policy", "labels": {"fr": "contrat", "en": "policy"}, "remark": null}],
                 "nextCursor": null, "_links": {"self": {"href": "/api/v1/glossary"}}}""");

        McpSchema.ReadResourceResult glossary;
        try (var mcp = mcp()) {
            assertThat(mcp.raw().listResourceTemplates().resourceTemplates())
                    .extracting(McpSchema.ResourceTemplate::uriTemplate)
                    .containsExactlyInAnyOrder("catalog://products/{code}", "jurisdiction://{country}/rules");
            assertThat(mcp.raw().listResources().resources())
                    .extracting(McpSchema.Resource::uri)
                    .containsExactly("glossary://terms");
            glossary = mcp.raw().readResource(new McpSchema.ReadResourceRequest("glossary://terms"));
        }

        assertThat(CORE.last().path()).isEqualTo("/api/v1/glossary");
        assertThat(CORE.last().header("Authorization")).isEqualTo("Bearer " + token);
        var contents = (McpSchema.TextResourceContents) glossary.contents().getFirst();
        assertThat(contents.mimeType()).isEqualTo("application/json");
        JsonNode terms = json.readTree(contents.text()).path("terms");
        assertThat(terms.get(0).path("apiTerm").asString()).isEqualTo("quote");
        assertThat(terms.get(0).path("fr").asString()).isEqualTo("devis");
    }

    @Test
    void le_glossaire_suit_les_pages() {
        CORE.on("GET", "/api/v1/glossary", 200, """
                {"items": [{"apiTerm": "quote", "labels": {"fr": "devis", "en": "quote"}}],
                 "nextCursor": "c2", "_links": {"self": {"href": "/api/v1/glossary"}}}""");
        CORE.on("GET", "/api/v1/glossary?limit=200&cursor=c2", 200, """
                {"items": [{"apiTerm": "policy", "labels": {"fr": "contrat", "en": "policy"}}],
                 "nextCursor": null, "_links": {"self": {"href": "/api/v1/glossary"}}}""");

        McpSchema.ReadResourceResult glossary;
        try (var mcp = mcp()) {
            glossary = mcp.raw().readResource(new McpSchema.ReadResourceRequest("glossary://terms"));
        }

        String text = ((McpSchema.TextResourceContents) glossary.contents().getFirst()).text();
        assertThat(json.readTree(text).path("terms").size()).isEqualTo(2);
    }

    @Test
    void catalog_lit_l_offre_de_la_version_publiee() {
        CORE.on("GET", "/api/v1/catalog/products", 200, PRODUCTS);
        CORE.on("GET", "/api/v1/catalog/products/AUTO-PART-GN/versions/0.1/offer", 200, """
                {"productCode": "AUTO-PART-GN", "productName": "Auto Particulier Guinée", "versionNumber": "0.1",
                 "jurisdiction": "GN", "currency": "GNF", "plans": [], "variables": [], "_links": {"self": {"href": "/api/v1/catalog/products/AUTO-PART-GN/versions/0.1/offer"}}}""");

        McpSchema.ReadResourceResult offer;
        try (var mcp = mcp()) {
            offer = mcp.raw().readResource(new McpSchema.ReadResourceRequest("catalog://products/AUTO-PART-GN"));
        }

        var contents = (McpSchema.TextResourceContents) offer.contents().getFirst();
        assertThat(contents.uri()).isEqualTo("catalog://products/AUTO-PART-GN");
        JsonNode data = json.readTree(contents.text());
        assertThat(data.path("versionNumber").asString()).isEqualTo("0.1");
        assertThat(data.has("_links")).isFalse();
    }

    @Test
    void jurisdiction_lit_le_pack_du_pays() {
        CORE.on("GET", "/api/v1/jurisdiction-packs/GN", 200, """
                {"jurisdiction": "GN", "version": "2027.1", "currency": "GNF", "taxes": [],
                 "_links": {"self": {"href": "/api/v1/jurisdiction-packs/GN"}}}""");

        McpSchema.ReadResourceResult pack;
        try (var mcp = mcp()) {
            pack = mcp.raw().readResource(new McpSchema.ReadResourceRequest("jurisdiction://GN/rules"));
        }

        String text = ((McpSchema.TextResourceContents) pack.contents().getFirst()).text();
        assertThat(json.readTree(text).path("currency").asString()).isEqualTo("GNF");
    }

    @Test
    void un_pays_inconnu_du_coeur_ou_mal_ecrit_est_refuse() {
        try (var mcp = mcp()) {
            assertThatThrownBy(() -> mcp.raw().readResource(new McpSchema.ReadResourceRequest("jurisdiction://ML/rules")))
                    .isInstanceOf(McpError.class)
                    .hasMessageContaining("Ressource introuvable");
            assertThatThrownBy(() -> mcp.raw().readResource(new McpSchema.ReadResourceRequest("jurisdiction://guinee/rules")))
                    .isInstanceOf(McpError.class)
                    .hasMessageContaining("code pays");
        }
        assertThat(CORE.received()).extracting(request -> request.path()).containsExactly("/api/v1/jurisdiction-packs/ML");
    }
}
