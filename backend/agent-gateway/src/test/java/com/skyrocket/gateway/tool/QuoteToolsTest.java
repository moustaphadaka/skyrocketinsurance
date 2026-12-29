package com.skyrocket.gateway.tool;

import static org.assertj.core.api.Assertions.assertThat;

import com.skyrocket.gateway.support.GatewayTest;
import io.modelcontextprotocol.spec.McpSchema;
import java.util.Map;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

/** Outils devis : créer, compléter le risque, tarifer, comparer les formules ; jamais émettre. */
class QuoteToolsTest extends GatewayTest {

    static final String ID = "0193f6d0-0000-7000-8000-00000000b001";
    static final String QUOTE = "/api/v1/quotes/" + ID;

    static final String DRAFT = """
            {"id": "%s", "number": "DEV-2027-000001", "revision": 1, "reference": "DEV-2027-000001 R1",
             "status": "DRAFT",
             "party": {"id": "0193f6d0-0000-7000-8000-00000000a001", "displayName": "Mamadou DIALLO"},
             "product": {"code": "AUTO-PART-GN", "name": "Auto Particulier Guinée", "version": "0.1"},
             "plan": "TIERS", "options": [], "inputs": {},
             "answers": {"puissanceFiscale": 7, "zone": "CONAKRY"}, "effectiveDate": "2027-09-15",
             "createdAt": "2027-09-02T10:00:00Z", "createdBy": "agent", "rules": [],
             "_links": {"self": {"href": "/api/v1/quotes/%s"}, "update": {"href": "/api/v1/quotes/%s"},
                        "price": {"href": "/api/v1/quotes/%s/pricing"},
                        "compare": {"href": "/api/v1/quotes/%s/plan-comparisons"}}}"""
            .formatted(ID, ID, ID, ID, ID);

    static final String PRICED = """
            {"id": "%s", "number": "DEV-2027-000001", "revision": 1, "reference": "DEV-2027-000001 R1",
             "status": "PRICED",
             "party": {"id": "0193f6d0-0000-7000-8000-00000000a001", "displayName": "Mamadou DIALLO"},
             "product": {"code": "AUTO-PART-GN", "name": "Auto Particulier Guinée", "version": "0.1"},
             "plan": "TIERS", "options": [], "inputs": {},
             "answers": {"puissanceFiscale": 7, "zone": "CONAKRY"}, "effectiveDate": "2027-09-15",
             "price": {"currency": "GNF", "plan": "TIERS", "termMonths": 12,
                       "coverages": [{"coverage": "RC", "premium": {"amount": "1450000", "currency": "GNF"}}],
                       "total": {"amount": "1685000", "currency": "GNF"}},
             "total": {"amount": "1685000", "currency": "GNF"},
             "createdAt": "2027-09-02T10:00:00Z", "createdBy": "agent", "rules": [],
             "_links": {"self": {"href": "/api/v1/quotes/%s"}, "issue": {"href": "/api/v1/quotes/%s/issue"}}}"""
            .formatted(ID, ID, ID);

    @Test
    void create_quote_dit_ou_lire_la_version_en_vente() {
        McpSchema.Tool tool;
        try (var mcp = mcp()) {
            tool = mcp.listTools().tools().stream()
                    .filter(t -> t.name().equals("create_quote"))
                    .findFirst()
                    .orElseThrow();
        }

        assertThat(json.valueToTree(tool.inputSchema()).path("properties").path("version").path("description").asString())
                .contains("versionNumber")
                .contains("get_product_details");
    }

    @Test
    void create_quote_rend_le_numero_et_les_actions() {
        CORE.on("POST", "/api/v1/quotes", 201, DRAFT, Map.of("ETag", "\"1\""));

        McpSchema.CallToolResult result;
        try (var mcp = mcp()) {
            result = mcp.call("create_quote", Map.of(
                    "partyId", "0193f6d0-0000-7000-8000-00000000a001",
                    "productCode", "AUTO-PART-GN",
                    "version", "0.1",
                    "plan", "TIERS",
                    "answers", Map.of("puissanceFiscale", 7, "zone", "CONAKRY"),
                    "effectiveDate", "2027-09-15"));
        }

        JsonNode sent = json.readTree(CORE.last().body());
        assertThat(sent.path("versionNumber").asString()).isEqualTo("0.1");
        assertThat(sent.path("answers").path("puissanceFiscale").asInt()).isEqualTo(7);
        assertThat(CORE.last().header("Idempotency-Key")).isNotBlank();
        assertThat(summary(result)).contains("DEV-2027-000001").contains("brouillon").contains("price_quote");
        JsonNode data = structured(result);
        assertThat(data.path("id").asString()).isEqualTo(ID);
        assertThat(data.path("status").asString()).isEqualTo("DRAFT");
        assertThat(data.has("premium")).isFalse();
        assertThat(data.path("actions").toString()).contains("price").contains("compare");
    }

    @Test
    void update_quote_risk_relit_le_devis_puis_envoie_if_match() {
        CORE.on("GET", QUOTE, 200, DRAFT, Map.of("ETag", "\"3\""));
        CORE.on("PUT", QUOTE, 200, DRAFT, Map.of("ETag", "\"4\""));

        try (var mcp = mcp()) {
            mcp.call("update_quote_risk", Map.of("quoteId", ID, "answers", Map.of("zone", "INTERIEUR")));
        }

        assertThat(CORE.received()).extracting(request -> request.method()).containsExactly("GET", "PUT");
        assertThat(CORE.last().header("If-Match")).isEqualTo("\"3\"");
        JsonNode sent = json.readTree(CORE.last().body());
        assertThat(sent.path("answers").path("zone").asString()).isEqualTo("INTERIEUR");
        assertThat(sent.path("answers").path("puissanceFiscale").asInt()).isEqualTo(7);
        assertThat(sent.path("partyId").asString()).isEqualTo("0193f6d0-0000-7000-8000-00000000a001");
        assertThat(sent.path("productCode").asString()).isEqualTo("AUTO-PART-GN");
        assertThat(sent.path("plan").asString()).isEqualTo("TIERS");
    }

    @Test
    void update_quote_risk_sur_un_devis_modifie_dit_de_relire() {
        CORE.on("GET", QUOTE, 200, DRAFT, Map.of("ETag", "\"3\""));
        CORE.on("PUT", QUOTE, 412, """
                {"title": "Ressource modifiée entre-temps", "status": 412, "code": "PRECONDITION_FAILED",
                 "retryable": false, "detail": "Le devis a changé depuis sa lecture.", "errors": [], "remediation": []}""");

        McpSchema.CallToolResult result;
        try (var mcp = mcp()) {
            result = mcp.call("update_quote_risk", Map.of("quoteId", ID, "plan", "TOUS_RISQUES"));
        }

        assertThat(result.isError()).isTrue();
        assertThat(summary(result)).contains("relisez le devis");
    }

    @Test
    void price_quote_resume_la_prime_totale() {
        CORE.on("GET", QUOTE, 200, DRAFT, Map.of("ETag", "\"2\""));
        CORE.on("POST", QUOTE + "/pricing", 200, PRICED, Map.of("ETag", "\"3\""));

        McpSchema.CallToolResult result;
        try (var mcp = mcp()) {
            result = mcp.call("price_quote", Map.of("quoteId", ID, "idempotencyKey", "tarif-1"));
        }

        assertThat(CORE.last().header("If-Match")).isEqualTo("\"2\"");
        assertThat(CORE.last().header("Idempotency-Key")).isEqualTo("tarif-1");
        assertThat(summary(result)).contains("1 685 000 GNF").contains("DEV-2027-000001 R1");
        assertThat(structured(result).path("premium").path("amount").asString()).isEqualTo("1685000");
        assertThat(structured(result).path("actions").toString()).doesNotContain("issue");
    }

    @Test
    void compare_plans_liste_chaque_formule_et_sa_prime() {
        CORE.on("POST", QUOTE + "/plan-comparisons", 200, """
                {"items": [
                  {"plan": "TIERS", "name": "Tiers",
                   "price": {"currency": "GNF", "total": {"amount": "1685000", "currency": "GNF"}}},
                  {"plan": "TOUS_RISQUES", "name": "Tous risques",
                   "price": {"currency": "GNF", "total": {"amount": "3210000", "currency": "GNF"}}},
                  {"plan": "FLOTTE", "name": "Flotte", "error": "Réservée aux flottes de plus de 5 véhicules."}],
                 "_links": {"self": {"href": "/api/v1/quotes/%s/plan-comparisons"}}}""".formatted(ID));

        McpSchema.CallToolResult result;
        try (var mcp = mcp()) {
            result = mcp.call("compare_plans", Map.of("quoteId", ID));
        }

        assertThat(summary(result))
                .contains("Tiers : 1 685 000 GNF")
                .contains("Tous risques : 3 210 000 GNF")
                .contains("Flotte : non tarifable (Réservée aux flottes de plus de 5 véhicules.)");
        assertThat(structured(result).path("plans").size()).isEqualTo(3);
    }
}
