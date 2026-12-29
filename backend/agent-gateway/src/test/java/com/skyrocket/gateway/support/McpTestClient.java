package com.skyrocket.gateway.support;

import io.modelcontextprotocol.client.McpClient;
import io.modelcontextprotocol.client.McpSyncClient;
import io.modelcontextprotocol.client.transport.HttpClientStreamableHttpTransport;
import io.modelcontextprotocol.spec.McpSchema;
import java.time.Duration;
import java.util.Map;

/** Client MCP de test (SDK Java, HTTP « streamable ») qui présente un jeton d'accès à chaque requête. */
public final class McpTestClient implements AutoCloseable {

    private final McpSyncClient client;

    private McpTestClient(McpSyncClient client) {
        this.client = client;
    }

    /** Ouvre une session MCP sur la passerelle locale. */
    public static McpTestClient connect(int port, String token) {
        HttpClientStreamableHttpTransport transport = HttpClientStreamableHttpTransport.builder(
                        "http://localhost:" + port)
                .endpoint("/mcp")
                .httpRequestCustomizer(
                        (request, method, uri, body, context) -> request.header("Authorization", "Bearer " + token))
                .build();
        McpSyncClient client = McpClient.sync(transport)
                .requestTimeout(Duration.ofSeconds(20))
                .clientInfo(new McpSchema.Implementation("tests-skyrocket", "0"))
                .build();
        client.initialize();
        return new McpTestClient(client);
    }

    public McpSchema.ListToolsResult listTools() {
        return client.listTools();
    }

    public McpSchema.CallToolResult call(String tool, Map<String, Object> arguments) {
        return client.callTool(new McpSchema.CallToolRequest(tool, arguments));
    }

    public McpSyncClient raw() {
        return client;
    }

    @Override
    public void close() {
        client.closeGracefully();
    }
}
