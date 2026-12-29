package com.skyrocket.core.discovery;

import com.skyrocket.core.common.ApiProperties;
import com.skyrocket.kernel.error.BusinessException;
import com.skyrocket.kernel.error.ErrorCode;
import com.skyrocket.kernel.error.LocalizedMessage;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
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

    private final ApiProperties api;
    private final OpenApiDocuments documents;
    private final String llmsTxt;

    public DiscoveryController(ApiProperties api, OpenApiDocuments documents) {
        this.api = api;
        this.documents = documents;
        this.llmsTxt = readLlmsTxt()
                .replace("{{baseUrl}}", api.baseUrl())
                .replace("{{mcpUrl}}", api.mcpUrl() == null ? "" : api.mcpUrl());
    }

    @GetMapping(value = "/.well-known/api-catalog", produces = LINKSET_JSON)
    Map<String, Object> getApiCatalog() {
        return Map.of(
                "linkset",
                List.of(Map.of(
                        "anchor", api.baseUrl() + "/api/v1",
                        "service-desc", List.of(Map.of("href", api.baseUrl() + "/openapi/all.json", "type", OPENAPI_JSON)),
                        "service-doc", List.of(Map.of("href", api.baseUrl() + "/llms.txt", "type", "text/markdown")))));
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
