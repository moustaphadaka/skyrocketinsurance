package com.skyrocket.gateway.tool;

import static org.assertj.core.api.Assertions.assertThat;

import com.skyrocket.gateway.core.CoreProblem;
import io.modelcontextprotocol.spec.McpSchema;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Les erreurs du cœur arrivent à l'agent avec leur détail, leurs champs et leurs pistes. */
class ToolResultsTest {

    final JsonMapper json = JsonMapper.builder().build();

    static String text(McpSchema.CallToolResult result) {
        return ((McpSchema.TextContent) result.content().getFirst()).text();
    }

    @Test
    void une_erreur_du_coeur_garde_detail_champs_et_pistes() {
        JsonNode problem = json.readTree("""
                {"title": "Requête invalide", "status": 422, "code": "VALIDATION_FAILED", "retryable": false,
                 "detail": "Le devis est incomplet.",
                 "errors": [{"pointer": "/answers/zone", "code": "REQUIRED", "message": "La zone est obligatoire."}],
                 "remediation": [{"action": "FIX_FIELDS",
                                  "description": "Corrigez les champs signalés puis relancez la tarification."}]}""");

        McpSchema.CallToolResult result = ToolResults.error(new CoreProblem(422, problem));

        assertThat(result.isError()).isTrue();
        assertThat(text(result))
                .contains("Le devis est incomplet.")
                .contains("/answers/zone : La zone est obligatoire.")
                .contains("Corrigez les champs signalés puis relancez la tarification.")
                .doesNotContain("réessayez");
        assertThat(result.structuredContent()).isEqualTo(problem);
    }

    @Test
    void une_panne_dit_de_reessayer() {
        McpSchema.CallToolResult down = ToolResults.error(CoreProblem.unavailable());
        McpSchema.CallToolResult busy = ToolResults.error(new CoreProblem(503, json.readTree("""
                {"title": "Service indisponible", "status": 503, "code": "INTERNAL_ERROR", "retryable": true,
                 "detail": "Erreur interne."}""")));

        assertThat(down.isError()).isTrue();
        assertThat(text(down)).contains("réessayez");
        assertThat(busy.isError()).isTrue();
        assertThat(text(busy)).contains("réessayez");
    }
}
