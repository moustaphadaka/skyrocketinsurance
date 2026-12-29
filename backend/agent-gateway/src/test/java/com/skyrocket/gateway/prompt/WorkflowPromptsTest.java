package com.skyrocket.gateway.prompt;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.skyrocket.gateway.support.GatewayTest;
import io.modelcontextprotocol.spec.McpError;
import io.modelcontextprotocol.spec.McpSchema;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** Prompts MCP dérivés des workflows Arazzo (§9.9, ADR-0044) : un prompt guide l'agent d'outil en outil. */
class WorkflowPromptsTest extends GatewayTest {

    static final Map<String, Object> SOUSCRIPTION = Map.of(
            "client", "Mamadou DIALLO",
            "productCode", "AUTO-PART-GN",
            "versionNumber", "0.1",
            "plan", "TIERS_PLUS",
            "effectiveDate", "2027-01-15",
            "answers", "{\"usage\":\"PRIVE\",\"puissanceFiscale\":7}");

    @Test
    void les_prompts_sont_annonces_avec_leurs_arguments() {
        McpSchema.ListPromptsResult prompts;
        try (var mcp = mcp()) {
            prompts = mcp.raw().listPrompts();
        }

        assertThat(prompts.prompts())
                .extracting(McpSchema.Prompt::name)
                .containsExactlyInAnyOrder("souscrire_assurance_auto", "comparer_formules");
        McpSchema.Prompt souscrire = prompts.prompts().stream()
                .filter(prompt -> prompt.name().equals("souscrire_assurance_auto"))
                .findFirst()
                .orElseThrow();
        assertThat(souscrire.title()).isNotBlank();
        assertThat(souscrire.description()).contains("devis");
        assertThat(souscrire.arguments())
                .extracting(McpSchema.PromptArgument::name)
                .containsExactly("client", "productCode", "versionNumber", "plan", "effectiveDate", "answers");
        assertThat(souscrire.arguments()).allMatch(McpSchema.PromptArgument::required);
        assertThat(souscrire.arguments()).allSatisfy(argument -> assertThat(argument.description()).isNotBlank());
        assertThat(souscrire.meta())
                .containsEntry("com.skyrocket/workflowId", "preparerDevisAuto")
                .containsEntry("com.skyrocket/arazzo", "souscription-auto.arazzo.yaml");
    }

    @Test
    void le_prompt_de_souscription_cite_chaque_etape_et_son_outil() {
        McpSchema.GetPromptResult result;
        try (var mcp = mcp()) {
            result = mcp.raw().getPrompt(new McpSchema.GetPromptRequest("souscrire_assurance_auto", SOUSCRIPTION));
        }

        assertThat(result.messages()).hasSize(1);
        assertThat(result.messages().getFirst().role()).isEqualTo(McpSchema.Role.USER);
        String text = ((McpSchema.TextContent) result.messages().getFirst().content()).text();
        assertThat(text)
                .contains("Mamadou DIALLO", "AUTO-PART-GN", "TIERS_PLUS", "2027-01-15", "\"puissanceFiscale\":7")
                .contains("`find_customer`", "`create_quote`", "`price_quote`")
                .containsSubsequence("trouverClient", "creerDevis", "tarifer", "emettreEtDemanderAcceptation",
                        "accepterDevis", "demanderPaiementVirement", "validerVirement", "emettreContrat");
        assertThat(lineOf(text, "emettre (")).contains("À faire par un utilisateur dans l'application");
        assertThat(lineOf(text, "declarerVirement")).contains("À faire par un utilisateur dans l'application");
        assertThat(lineOf(text, "attendrePieces")).contains("`list_required_documents`", "`get_document_status`");
        assertThat(lineOf(text, "lireAttestation")).contains("`get_attestation`");
    }

    @Test
    void le_prompt_de_comparaison_utilise_l_outil_de_comparaison() {
        McpSchema.GetPromptResult result;
        try (var mcp = mcp()) {
            result = mcp.raw()
                    .getPrompt(new McpSchema.GetPromptRequest(
                            "comparer_formules", Map.of("quoteId", "0190a1b2-0000-7000-8000-000000000001")));
        }

        String text = ((McpSchema.TextContent) result.messages().getFirst().content()).text();
        assertThat(text).contains("0190a1b2-0000-7000-8000-000000000001", "`compare_plans`");
        assertThat(text).doesNotContain("À faire par un utilisateur");
    }

    @Test
    void un_argument_obligatoire_manquant_est_refuse() {
        Map<String, Object> incomplete = new java.util.HashMap<>(SOUSCRIPTION);
        incomplete.remove("plan");
        incomplete.put("client", "  ");

        try (var mcp = mcp()) {
            assertThatThrownBy(() -> mcp.raw().getPrompt(new McpSchema.GetPromptRequest("souscrire_assurance_auto", incomplete)))
                    .isInstanceOfSatisfying(McpError.class, error -> {
                        assertThat(error.getJsonRpcError().code()).isEqualTo(McpSchema.ErrorCodes.INVALID_PARAMS);
                        assertThat(error.getJsonRpcError().message()).contains("client", "plan");
                    });
        }
    }

    private static String lineOf(String text, String marker) {
        return text.lines().filter(line -> line.contains(marker)).findFirst().orElseThrow(
                () -> new AssertionError("Aucune ligne avec « " + marker + " » dans :\n" + text));
    }
}
