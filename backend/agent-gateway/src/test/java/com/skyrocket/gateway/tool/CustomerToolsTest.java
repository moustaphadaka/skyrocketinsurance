package com.skyrocket.gateway.tool;

import static org.assertj.core.api.Assertions.assertThat;

import com.skyrocket.gateway.support.GatewayTest;
import io.modelcontextprotocol.spec.McpSchema;
import java.util.Map;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

/** Outils clients : retrouver un client, le créer avec son consentement. */
class CustomerToolsTest extends GatewayTest {

    static final String FOUND = """
            {"items": [{"id": "0193f6d0-0000-7000-8000-00000000a001", "kind": "PERSON", "displayName": "Mamadou DIALLO",
                        "primaryPhone": "+224622123456", "birthDate": "1985-04-12", "kycLevel": "BASIC", "score": 0.97,
                        "matchedOn": ["PHONE"], "_links": {"self": {"href": "/api/v1/parties/0193f6d0-0000-7000-8000-00000000a001"}}}],
             "_links": {"self": {"href": "/api/v1/parties/search"}}}""";

    static final String CREATED = """
            {"id": "0193f6d0-0000-7000-8000-00000000a002", "kind": "PERSON", "displayName": "Aïssatou BARRY",
             "person": {"firstName": "Aïssatou", "lastName": "BARRY"}, "identifiers": [],
             "contacts": [{"kind": "PHONE", "value": "+224655000111", "primary": true}], "consents": [],
             "kycLevel": "NONE", "preferredLanguage": "fr", "createdAt": "2027-09-02T10:00:00Z", "createdBy": "agent",
             "_links": {"self": {"href": "/api/v1/parties/0193f6d0-0000-7000-8000-00000000a002"}}}""";

    static final Map<String, Object> NEW_CUSTOMER = Map.of(
            "firstName", "Aïssatou",
            "lastName", "Barry",
            "phone", "+224655000111",
            "dataProcessingConsent", true,
            "idempotencyKey", "creation-barry-1");

    @Test
    void find_customer_cherche_par_telephone_ou_nom() {
        CORE.on("POST", "/api/v1/parties/search", 200, FOUND);

        McpSchema.CallToolResult result;
        try (var mcp = mcp()) {
            result = mcp.call("find_customer", Map.of("query", "622 12 34 56"));
        }

        JsonNode sent = json.readTree(CORE.last().body());
        assertThat(sent.path("text").asString()).isEqualTo("622 12 34 56");
        assertThat(CORE.last().header("Idempotency-Key")).isNotBlank();
        assertThat(summary(result)).startsWith("1 client trouvé : Mamadou DIALLO (");
        assertThat(structured(result).path("customers").get(0).path("id").asString())
                .isEqualTo("0193f6d0-0000-7000-8000-00000000a001");
    }

    @Test
    void create_customer_transmet_la_cle_d_idempotence() {
        CORE.on("POST", "/api/v1/parties", 201, CREATED);

        McpSchema.CallToolResult result;
        try (var mcp = mcp()) {
            result = mcp.call("create_customer", NEW_CUSTOMER);
        }

        assertThat(result.isError()).isFalse();
        assertThat(CORE.last().header("Idempotency-Key")).isEqualTo("creation-barry-1");
        JsonNode sent = json.readTree(CORE.last().body());
        assertThat(sent.path("kind").asString()).isEqualTo("PERSON");
        assertThat(sent.path("person").path("lastName").asString()).isEqualTo("Barry");
        assertThat(sent.path("contacts").get(0).path("value").asString()).isEqualTo("+224655000111");
        assertThat(sent.path("consents").get(0).path("purpose").asString()).isEqualTo("DATA_PROCESSING");
        assertThat(sent.path("consents").get(0).path("granted").asBoolean()).isTrue();
        assertThat(summary(result)).contains("Aïssatou BARRY").contains("0193f6d0-0000-7000-8000-00000000a002");
    }

    @Test
    void un_doublon_possible_revient_avec_ses_pistes() {
        CORE.on("POST", "/api/v1/parties", 409, """
                {"title": "Doublon possible", "status": 409, "code": "PARTY_DUPLICATE_SUSPECTED", "retryable": false,
                 "detail": "Ce client existe peut-être déjà : Mamadou DIALLO (+224622123456 ; même téléphone).",
                 "errors": [],
                 "remediation": [{"action": "ACKNOWLEDGE_DUPLICATES",
                                  "description": "Ouvrez la fiche existante, ou reconnaissez chaque candidat."}]}""");

        McpSchema.CallToolResult result;
        try (var mcp = mcp()) {
            result = mcp.call("create_customer", NEW_CUSTOMER);
        }

        assertThat(result.isError()).isTrue();
        assertThat(summary(result))
                .contains("Ce client existe peut-être déjà : Mamadou DIALLO")
                .contains("Piste : Ouvrez la fiche existante");
    }

    @Test
    void sans_consentement_le_client_n_est_pas_cree() {
        try (var mcp = mcp()) {
            McpSchema.CallToolResult result = mcp.call(
                    "create_customer",
                    Map.of("firstName", "Aïssatou", "lastName", "Barry", "phone", "+224655000111",
                            "dataProcessingConsent", false));

            assertThat(result.isError()).isTrue();
            assertThat(summary(result)).contains("consentement");
        }
        assertThat(CORE.received()).isEmpty();
    }
}
