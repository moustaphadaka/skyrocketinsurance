package com.skyrocket.gateway.support;

import io.modelcontextprotocol.spec.McpSchema;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** Base des tests des outils : passerelle complète, cœur remplacé par un bouchon, client MCP réel. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import(TestTokens.Decoder.class)
public abstract class GatewayTest {

    protected static final CoreStub CORE = CoreStub.start();

    @LocalServerPort
    protected int port;

    @Autowired
    protected ObjectMapper json;

    protected final String token = TestTokens.agent(UUID.randomUUID());

    @DynamicPropertySource
    static void gateway(DynamicPropertyRegistry registry) {
        registry.add("skyrocket.gateway.issuer-uri", () -> TestTokens.ISSUER);
        registry.add("skyrocket.gateway.core-url", CORE::url);
    }

    @BeforeEach
    void resetCore() {
        CORE.reset();
    }

    protected McpTestClient mcp() {
        return McpTestClient.connect(port, token);
    }

    /** Premier texte du résultat : le résumé en français. */
    protected static String summary(McpSchema.CallToolResult result) {
        return ((McpSchema.TextContent) result.content().getFirst()).text();
    }

    protected JsonNode structured(McpSchema.CallToolResult result) {
        return json.valueToTree(result.structuredContent());
    }
}
