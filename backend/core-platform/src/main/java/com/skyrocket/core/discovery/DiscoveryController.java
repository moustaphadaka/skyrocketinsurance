package com.skyrocket.core.discovery;

import com.skyrocket.core.common.ApiProperties;
import com.skyrocket.kernel.error.BusinessException;
import com.skyrocket.kernel.error.ErrorCode;
import com.skyrocket.kernel.error.LocalizedMessage;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.core.io.ClassPathResource;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.JsonNode;

/**
 * Découverte de la plateforme par les humains et les agents IA (§9.2). Les métadonnées de ressource
 * protégée (RFC 9728) sont servies par Spring Security, configuré dans {@code SecurityConfig}.
 */
@RestController
public class DiscoveryController {

    static final String LINKSET_JSON = "application/linkset+json";
    static final String OPENAPI_JSON = "application/vnd.oai.openapi+json";
    static final String MARKDOWN = "text/markdown;charset=UTF-8";
    static final String ARAZZO_YAML = "application/vnd.oai.workflows+yaml";

    private final ApiProperties api;
    private final OpenApiDocuments documents;
    private final ArazzoDocuments workflows;
    private final String llmsTxt;

    public DiscoveryController(ApiProperties api, OpenApiDocuments documents, ArazzoDocuments workflows) {
        this.api = api;
        this.documents = documents;
        this.workflows = workflows;
        this.llmsTxt = readLlmsTxt()
                .replace("{{workflows}}", workflowLines(workflows))
                .replace("{{baseUrl}}", api.baseUrl())
                .replace("{{mcpUrl}}", api.mcpUrl() == null ? "" : api.mcpUrl());
    }

    @GetMapping(value = "/.well-known/api-catalog", produces = LINKSET_JSON)
    Map<String, Object> getApiCatalog() {
        List<Map<String, String>> descriptions = new ArrayList<>();
        descriptions.add(Map.of("href", api.baseUrl() + "/openapi/all.json", "type", OPENAPI_JSON));
        workflows.index().forEach(document -> descriptions.add(Map.of("href", href(document), "type", ARAZZO_YAML)));
        return Map.of(
                "linkset",
                List.of(Map.of(
                        "anchor", api.baseUrl() + "/api/v1",
                        "service-desc", descriptions,
                        "service-doc", List.of(Map.of("href", api.baseUrl() + "/llms.txt", "type", "text/markdown")))));
    }

    /** Catalogue des workflows Arazzo : documents, workflows, rôles qui les exécutent, risque et prompt MCP. */
    @GetMapping(value = "/arazzo", produces = "application/json")
    Map<String, Object> getWorkflowCatalog() {
        List<Map<String, Object>> items = new ArrayList<>();
        for (ArazzoDocuments.Document document : workflows.index()) {
            List<Map<String, Object>> entries = new ArrayList<>();
            for (ArazzoDocuments.Workflow workflow : document.workflows()) {
                Map<String, Object> entry = new LinkedHashMap<>();
                entry.put("workflowId", workflow.workflowId());
                entry.put("summary", workflow.summary());
                entry.put("actors", workflow.actors());
                entry.put("agentRisk", workflow.agentRisk());
                if (workflow.mcpPrompt() != null) {
                    entry.put("mcpPrompt", workflow.mcpPrompt());
                }
                entries.add(entry);
            }
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("name", document.name());
            item.put("title", document.title());
            item.put("summary", document.summary());
            item.put("href", href(document));
            item.put("workflows", entries);
            items.add(item);
        }
        return Map.of("items", items);
    }

    /** Un document Arazzo, tel qu'il est versionné dans {@code contracts/arazzo}. */
    @GetMapping(value = "/arazzo/{name}", produces = ARAZZO_YAML)
    String getWorkflowDocument(@PathVariable String name) {
        return workflows
                .find(name)
                .orElseThrow(() -> new BusinessException(
                        ErrorCode.RESOURCE_NOT_FOUND,
                        LocalizedMessage.of(
                                "Aucun workflow Arazzo « " + name + " ». Liste : " + api.baseUrl() + "/arazzo.",
                                "No Arazzo workflow \"" + name + "\". List: " + api.baseUrl() + "/arazzo.")));
    }

    private String href(ArazzoDocuments.Document document) {
        return api.baseUrl() + "/arazzo/" + document.name();
    }

    /** Liste Markdown des documents Arazzo pour llms.txt ; {{baseUrl}} est remplacé ensuite. */
    private static String workflowLines(ArazzoDocuments workflows) {
        StringBuilder lines = new StringBuilder();
        for (ArazzoDocuments.Document document : workflows.index()) {
            lines.append("- [").append(document.title()).append("]({{baseUrl}}/arazzo/").append(document.name())
                    .append(") : ").append(document.summary()).append(" Workflows : ");
            List<String> names = new ArrayList<>();
            for (ArazzoDocuments.Workflow workflow : document.workflows()) {
                names.add("`" + workflow.workflowId() + "` (" + workflow.agentRisk() + ")");
            }
            lines.append(String.join(", ", names)).append(".\n");
        }
        return lines.toString().stripTrailing();
    }

    @GetMapping(value = "/llms.txt", produces = MARKDOWN)
    String getLlmsTxt() {
        return llmsTxt;
    }

    @GetMapping(value = "/openapi/{module}.json", produces = OPENAPI_JSON)
    JsonNode getOpenApiDocument(@PathVariable String module) {
        return documents
                .find(module)
                .orElseThrow(() -> new BusinessException(
                        ErrorCode.RESOURCE_NOT_FOUND,
                        LocalizedMessage.of(
                                "Aucun contrat OpenAPI pour le module « " + module + " ». Modules disponibles : "
                                        + String.join(", ", documents.modules()) + ".",
                                "No OpenAPI contract for module \"" + module + "\". Available modules: "
                                        + String.join(", ", documents.modules()) + ".")));
    }

    private static String readLlmsTxt() {
        try {
            return new ClassPathResource("discovery/llms.txt").getContentAsString(StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException("discovery/llms.txt introuvable", e);
        }
    }
}
