package com.skyrocket.gateway.resource;

import com.skyrocket.gateway.core.CoreClient;
import com.skyrocket.gateway.core.CoreProblem;
import com.skyrocket.gateway.tool.CallContext;
import com.skyrocket.gateway.tool.CallerToken;
import com.skyrocket.gateway.tool.CatalogTools;
import com.skyrocket.gateway.tool.ToolResults;
import io.modelcontextprotocol.server.McpServerFeatures.SyncResourceSpecification;
import io.modelcontextprotocol.server.McpServerFeatures.SyncResourceTemplateSpecification;
import io.modelcontextprotocol.server.McpSyncServerExchange;
import io.modelcontextprotocol.spec.McpError;
import io.modelcontextprotocol.spec.McpSchema;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * Ressources MCP en lecture : l'offre d'un produit publié, le glossaire métier et les règles d'une juridiction. Chaque
 * lecture part au cœur avec le jeton de l'appelant, comme un outil.
 */
@Configuration(proxyBeanMethods = false)
public class SkyrocketResources {

    private static final Logger LOG = LoggerFactory.getLogger(SkyrocketResources.class);

    static final String JSON = "application/json";
    static final String CATALOG = "catalog://products/";
    static final String GLOSSARY = "glossary://terms";
    static final Pattern JURISDICTION = Pattern.compile("^jurisdiction://([^/]+)/rules$");
    static final Pattern COUNTRY = Pattern.compile("^[A-Z]{2}$");
    static final Pattern CODE = Pattern.compile("^[A-Za-z0-9._-]{1,64}$");

    /** Pages du glossaire lues au plus (200 termes chacune). */
    static final int GLOSSARY_PAGES = 20;

    /** Code JSON-RPC d'une ressource introuvable (spécification MCP). */
    static final int RESOURCE_NOT_FOUND = -32002;

    static final int INVALID_PARAMS = -32602;
    static final int INTERNAL_ERROR = -32603;

    private final CoreClient core;
    private final CatalogTools catalog;
    private final ObjectMapper json;

    public SkyrocketResources(CoreClient core, CatalogTools catalog, ObjectMapper json) {
        this.core = core;
        this.catalog = catalog;
        this.json = json;
    }

    @Bean
    List<SyncResourceSpecification> skyrocketResourceSpecifications() {
        McpSchema.Resource glossary = McpSchema.Resource.builder(GLOSSARY, "glossary")
                .title("Glossaire métier")
                .description("Termes de l'API et leurs libellés en français et en anglais (devis, contrat, garantie…),"
                        + " pour parler au client avec les mots de l'assurance.")
                .mimeType(JSON)
                .build();
        return List.of(new SyncResourceSpecification(
                glossary, (exchange, request) -> read(exchange, request.uri(), "glossary", this::glossary)));
    }

    @Bean
    List<SyncResourceTemplateSpecification> skyrocketResourceTemplateSpecifications() {
        McpSchema.ResourceTemplate product = McpSchema.ResourceTemplate.builder(CATALOG + "{code}", "product-offer")
                .title("Offre d'un produit")
                .description("Offre de la version en vente d'un produit : formules, garanties, questionnaire ou"
                        + " variables, devise. Le code vient de search_products.")
                .mimeType(JSON)
                .build();
        McpSchema.ResourceTemplate rules = McpSchema.ResourceTemplate.builder(
                        "jurisdiction://{country}/rules", "jurisdiction-rules")
                .title("Règles d'une juridiction")
                .description("Pack réglementaire en vigueur d'un pays (GN, SN, CI) : taxes, frais, garanties"
                        + " obligatoires, primes minimales.")
                .mimeType(JSON)
                .build();
        return List.of(
                new SyncResourceTemplateSpecification(
                        product, (exchange, request) -> read(exchange, request.uri(), "product-offer", call -> offer(
                                call, request.uri()))),
                new SyncResourceTemplateSpecification(
                        rules, (exchange, request) -> read(exchange, request.uri(), "jurisdiction-rules", call -> pack(
                                call, request.uri()))));
    }

    private JsonNode offer(CallContext call, String uri) {
        String code = uri.substring(CATALOG.length());
        if (!CODE.matcher(code).matches()) {
            throw new IllegalArgumentException("code produit invalide dans « " + uri + " » ; prenez celui de"
                    + " search_products.");
        }
        return catalog.publishedOffer(call, code).orElseThrow(() -> McpError.builder(RESOURCE_NOT_FOUND)
                .message("Aucun produit publié de code « " + code + " ».")
                .build());
    }

    private JsonNode glossary(CallContext call) {
        ObjectNode data = json.createObjectNode();
        ArrayNode terms = data.putArray("terms");
        String cursor = null;
        for (int page = 0; page < GLOSSARY_PAGES; page++) {
            Map<String, String> query = new LinkedHashMap<>();
            query.put("limit", "200");
            query.put("cursor", cursor);
            JsonNode body = core.get(call, "/api/v1/glossary", query).body();
            for (JsonNode term : body.path("items")) {
                ObjectNode item = terms.addObject();
                item.set("apiTerm", term.path("apiTerm"));
                item.set("fr", term.path("labels").path("fr"));
                item.set("en", term.path("labels").path("en"));
                if (term.hasNonNull("remark")) {
                    item.set("remark", term.get("remark"));
                }
            }
            cursor = body.path("nextCursor").isString() ? body.get("nextCursor").asString() : null;
            if (cursor == null) {
                break;
            }
        }
        return data;
    }

    private JsonNode pack(CallContext call, String uri) {
        var matcher = JURISDICTION.matcher(uri);
        if (!matcher.matches() || !COUNTRY.matcher(matcher.group(1)).matches()) {
            throw new IllegalArgumentException("« " + uri + " » : le pays est un code pays ISO à deux lettres"
                    + " majuscules (GN, SN, CI).");
        }
        ObjectNode pack = (ObjectNode) core.get(call, "/api/v1/jurisdiction-packs/" + matcher.group(1), Map.of())
                .body()
                .deepCopy();
        pack.remove("_links");
        return pack;
    }

    /** Lecture avec le jeton de l'appelant ; les erreurs du cœur deviennent des erreurs JSON-RPC lisibles. */
    private McpSchema.ReadResourceResult read(
            McpSyncServerExchange exchange, String uri, String name, Function<CallContext, JsonNode> reader) {
        String token = CallerToken.of(exchange).orElseThrow(() -> McpError.builder(INVALID_PARAMS)
                .message("Aucun jeton d'accès sur la requête : reconnectez-vous.")
                .build());
        CallContext call = new CallContext(token, "resource:" + name, CallerToken.intent(exchange, Map.of()));
        try {
            JsonNode data = reader.apply(call);
            return new McpSchema.ReadResourceResult(
                    List.of(new McpSchema.TextResourceContents(uri, JSON, json.writeValueAsString(data))));
        } catch (CoreProblem problem) {
            throw McpError.builder(problem.status() == 404 ? RESOURCE_NOT_FOUND : INTERNAL_ERROR)
                    .message(ToolResults.describe(problem, null))
                    .data(problem.problem())
                    .build();
        } catch (IllegalArgumentException invalid) {
            throw McpError.builder(INVALID_PARAMS).message(invalid.getMessage()).build();
        } catch (McpError error) {
            throw error;
        } catch (RuntimeException unexpected) {
            LOG.error("Échec inattendu de la ressource {}", name, unexpected);
            throw McpError.builder(INTERNAL_ERROR)
                    .message(ToolResults.describe(CoreProblem.unavailable(), null))
                    .build();
        }
    }
}
