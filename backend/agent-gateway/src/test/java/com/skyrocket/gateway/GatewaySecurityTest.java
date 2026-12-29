package com.skyrocket.gateway;

import static org.assertj.core.api.Assertions.assertThat;

import com.skyrocket.gateway.support.TestTokens;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** La passerelle MCP est une ressource protégée OAuth (RFC 9728) qui n'accepte que les jetons émis pour elle. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import(TestTokens.Decoder.class)
class GatewaySecurityTest {

    static final String INITIALIZE = """
            {"jsonrpc": "2.0", "id": 1, "method": "initialize",
             "params": {"protocolVersion": "2025-06-18", "capabilities": {},
                        "clientInfo": {"name": "test", "version": "0"}}}""";

    @LocalServerPort
    int port;

    @Autowired
    ObjectMapper json;

    final HttpClient http = HttpClient.newHttpClient();

    @DynamicPropertySource
    static void gateway(DynamicPropertyRegistry registry) {
        registry.add("skyrocket.gateway.issuer-uri", () -> TestTokens.ISSUER);
    }

    HttpResponse<String> initialize(String token) throws Exception {
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/mcp"))
                .header("Content-Type", "application/json")
                .header("Accept", "application/json, text/event-stream")
                .POST(HttpRequest.BodyPublishers.ofString(INITIALIZE));
        if (token != null) {
            request.header("Authorization", "Bearer " + token);
        }
        return http.send(request.build(), HttpResponse.BodyHandlers.ofString());
    }

    @Test
    void sans_jeton_la_reponse_indique_les_metadonnees() throws Exception {
        HttpResponse<String> response = initialize(null);

        assertThat(response.statusCode()).isEqualTo(401);
        assertThat(response.headers().firstValue("WWW-Authenticate"))
                .hasValueSatisfying(header -> assertThat(header)
                        .contains("resource_metadata=\"http://localhost:" + port
                                + "/.well-known/oauth-protected-resource\""));
    }

    @Test
    void les_metadonnees_nomment_keycloak() throws Exception {
        HttpResponse<String> response = http.send(
                HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/.well-known/oauth-protected-resource"))
                        .build(),
                HttpResponse.BodyHandlers.ofString());

        assertThat(response.statusCode()).isEqualTo(200);
        JsonNode metadata = json.readTree(response.body());
        assertThat(metadata.path("resource").asString()).isEqualTo("http://localhost:8081");
        assertThat(metadata.path("authorization_servers").get(0).asString()).isEqualTo(TestTokens.ISSUER);
        assertThat(metadata.path("authorization_servers").size()).isEqualTo(1);
        assertThat(metadata.path("bearer_methods_supported").get(0).asString()).isEqualTo("header");
    }

    @Test
    void un_jeton_d_une_autre_audience_est_refuse() throws Exception {
        String other = TestTokens.token(
                "agent", "skyrocket-backoffice", List.of("account"), List.of("UNDERWRITER"), UUID.randomUUID());

        assertThat(initialize(other).statusCode()).isEqualTo(401);
    }

    @Test
    void un_jeton_de_la_passerelle_ouvre_une_session_mcp() throws Exception {
        HttpResponse<String> response = initialize(TestTokens.agent(UUID.randomUUID()));

        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(response.headers().firstValue("Mcp-Session-Id")).isPresent();
        JsonNode result = json.readTree(response.body()).path("result");
        assertThat(result.path("serverInfo").path("name").asString()).isEqualTo("skyrocket");
        assertThat(result.path("instructions").asString()).contains("SkyRocket").contains("devis");
    }
}
