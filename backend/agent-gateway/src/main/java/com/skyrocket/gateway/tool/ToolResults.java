package com.skyrocket.gateway.tool;

import com.skyrocket.gateway.core.CoreProblem;
import io.modelcontextprotocol.spec.McpSchema;
import java.util.ArrayList;
import java.util.List;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Résultats d'outil : un court résumé en français, puis les données structurées ({@code structuredContent}, et leur
 * JSON en second texte pour les clients qui ne lisent que le texte). Une erreur garde le problème du cœur : détail,
 * champs en cause et pistes de résolution.
 */
public final class ToolResults {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private ToolResults() {}

    public static McpSchema.CallToolResult success(String summary, Object data) {
        return McpSchema.CallToolResult.builder()
                .addTextContent(summary)
                .addTextContent(JSON.writeValueAsString(data))
                .structuredContent(data)
                .isError(false)
                .build();
    }

    /** Erreur du cœur, transmise avec ses pistes. */
    public static McpSchema.CallToolResult error(CoreProblem error) {
        return error(error, null);
    }

    /** Erreur du cœur, avec un conseil propre à l'outil en plus des pistes du cœur. */
    public static McpSchema.CallToolResult error(CoreProblem error, String toolAdvice) {
        return McpSchema.CallToolResult.builder()
                .addTextContent(describe(error, toolAdvice))
                .structuredContent(error.problem())
                .isError(true)
                .build();
    }

    /** Texte d'une erreur du cœur : titre, statut, code, détail, champs en cause, pistes et conseils. */
    public static String describe(CoreProblem error, String toolAdvice) {
        JsonNode problem = error.problem();
        List<String> lines = new ArrayList<>();
        String title = problem.path("title").asString("Erreur");
        String detail = problem.path("detail").asString("");
        lines.add(title + " (HTTP " + error.status() + (error.code().isEmpty() ? "" : ", " + error.code()) + ")"
                + (detail.isEmpty() ? "." : " : " + detail));
        for (JsonNode violation : problem.path("errors")) {
            lines.add("- " + violation.path("pointer").asString("") + " : " + violation.path("message").asString(""));
        }
        for (JsonNode step : problem.path("remediation")) {
            String href = step.path("href").asString("");
            lines.add("Piste : " + step.path("description").asString(step.path("action").asString(""))
                    + (href.isEmpty() ? "" : " (" + step.path("method").asString("GET") + " " + href + ")"));
        }
        if (toolAdvice != null) {
            lines.add(toolAdvice);
        }
        String advice = advice(error);
        if (advice != null) {
            lines.add(advice);
        }
        return String.join("\n", lines);
    }

    /** Arguments refusés par la passerelle avant tout appel au cœur. */
    public static McpSchema.CallToolResult invalid(String message) {
        return McpSchema.CallToolResult.builder()
                .addTextContent("Arguments invalides : " + message)
                .isError(true)
                .build();
    }

    private static String advice(CoreProblem error) {
        if (error.retryable()) {
            return "Erreur passagère : réessayez dans un instant ; pour une action, gardez la même clé d'idempotence.";
        }
        return null;
    }
}
