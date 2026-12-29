package com.skyrocket.gateway.tool;

import com.skyrocket.gateway.core.CoreProblem;
import io.modelcontextprotocol.server.McpServerFeatures;
import io.modelcontextprotocol.spec.McpSchema;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.BiFunction;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Déclaration d'un outil MCP : nom, titre, description et schéma d'entrée pour l'agent ; risque et opération du cœur
 * dans {@code _meta} (annexe D) ; les quatre indications MCP. L'outil est orienté tâche : il peut appeler plusieurs
 * opérations du cœur, et {@code operationId} nomme la principale.
 */
public record ToolSpec(
        String name,
        String title,
        String description,
        Map<String, Object> inputSchema,
        ToolRisk risk,
        String operationId,
        boolean readOnly,
        boolean destructive,
        boolean idempotent,
        boolean openWorld) {

    private static final Logger LOG = LoggerFactory.getLogger(ToolSpec.class);

    /** Outil de lecture : sans effet, relançable. */
    public static ToolSpec read(
            String name, String title, String description, Map<String, Object> inputSchema, String operationId) {
        return new ToolSpec(name, title, description, inputSchema, ToolRisk.READ, operationId, true, false, true, false);
    }

    /** Action de faible risque : modifie un brouillon, jamais un engagement (contrat, encaissement). */
    public static ToolSpec low(
            String name,
            String title,
            String description,
            Map<String, Object> inputSchema,
            String operationId,
            boolean idempotent) {
        return new ToolSpec(
                name, title, description, inputSchema, ToolRisk.LOW, operationId, false, false, idempotent, false);
    }

    /** Spécification MCP : l'appel reçoit le jeton de l'appelant ; une erreur du cœur devient un résultat d'erreur. */
    public McpServerFeatures.SyncToolSpecification toSpecification(
            BiFunction<CallContext, Map<String, Object>, McpSchema.CallToolResult> handler) {
        Map<String, Object> meta = new LinkedHashMap<>();
        meta.put("com.skyrocket/risk", risk.value());
        meta.put("com.skyrocket/requiresApproval", false);
        meta.put("com.skyrocket/operationId", operationId);
        McpSchema.Tool tool = McpSchema.Tool.builder()
                .name(name)
                .title(title)
                .description(description)
                .inputSchema(inputSchema)
                .annotations(new McpSchema.ToolAnnotations(title, readOnly, destructive, idempotent, openWorld, null))
                .meta(meta)
                .build();
        return McpServerFeatures.SyncToolSpecification.builder()
                .tool(tool)
                .callHandler((exchange, request) -> {
                    var token = CallerToken.of(exchange);
                    if (token.isEmpty()) {
                        return ToolResults.invalid("Aucun jeton d'accès sur la requête : reconnectez-vous.");
                    }
                    CallContext call =
                            new CallContext(token.get(), name, CallerToken.intent(exchange, request.meta()));
                    Map<String, Object> arguments = request.arguments() == null ? Map.of() : request.arguments();
                    try {
                        return handler.apply(call, arguments);
                    } catch (CoreProblem problem) {
                        return ToolResults.error(problem);
                    } catch (IllegalArgumentException invalid) {
                        return ToolResults.invalid(invalid.getMessage());
                    } catch (RuntimeException unexpected) {
                        LOG.error("Échec inattendu de l'outil {}", name, unexpected);
                        return ToolResults.error(CoreProblem.unavailable());
                    }
                })
                .build();
    }
}
