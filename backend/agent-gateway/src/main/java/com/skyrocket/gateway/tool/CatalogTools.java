package com.skyrocket.gateway.tool;

import com.skyrocket.gateway.core.CoreClient;
import io.modelcontextprotocol.server.McpServerFeatures.SyncToolSpecification;
import io.modelcontextprotocol.spec.McpSchema;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/** Outils du catalogue : chercher un produit publié, lire ce qu'il faut pour le vendre. */
@Configuration(proxyBeanMethods = false)
public class CatalogTools {

    static final String PRODUCTS = "/api/v1/catalog/products";

    private final CoreClient core;
    private final ObjectMapper json;

    public CatalogTools(CoreClient core, ObjectMapper json) {
        this.core = core;
        this.json = json;
    }

    @Bean
    List<SyncToolSpecification> catalogToolSpecifications() {
        return List.of(
                ToolSpec.read(
                                "search_products",
                                "Chercher un produit",
                                "Liste les produits d'assurance publiés de l'assureur de l'utilisateur, avec leur version en"
                                        + " vente. Filtre facultatif sur le nom ou le code (sans tenir compte des accents)."
                                        + " Point de départ d'un devis : choisir un produit, puis lire son offre avec"
                                        + " get_product_details.",
                                Schemas.object(Map.of("query", Schemas.string("Mots du nom ou du code du produit, par"
                                        + " exemple « auto ».")), List.of()),
                                "listCatalogProducts")
                        .toSpecification(this::searchProducts),
                ToolSpec.read(
                                "get_product_details",
                                "Lire l'offre d'un produit",
                                "Formules, garanties (incluses, optionnelles, obligatoires par la loi), variables tarifaires"
                                        + " et questionnaire d'une version publiée d'un produit : tout ce qu'il faut pour"
                                        + " établir un devis. Sans version, la version en vente est lue.",
                                Schemas.object(
                                        Map.of(
                                                "productCode", Schemas.string("Code du produit, par exemple AUTO-PART-GN."),
                                                "version", Schemas.string("Version MAJEUR.MINEUR, par exemple 0.1 ;"
                                                        + " facultatif.")),
                                        List.of("productCode")),
                                "getProductOffer")
                        .toSpecification(this::productDetails));
    }

    McpSchema.CallToolResult searchProducts(CallContext call, Map<String, Object> arguments) {
        String query = Arguments.optionalString(arguments, "query");
        JsonNode page = core.get(call, PRODUCTS, Map.of("limit", "200")).body();
        ArrayNode products = json.createArrayNode();
        List<String> names = new ArrayList<>();
        for (JsonNode item : page.path("items")) {
            if (query != null && !matches(item, query)) {
                continue;
            }
            ObjectNode product = products.addObject();
            product.put("code", item.path("code").asString());
            product.put("name", item.path("name").asString());
            product.put("lineOfBusiness", item.path("lineOfBusiness").asString());
            product.put("jurisdiction", item.path("jurisdiction").asString());
            product.put("version", item.path("currentVersion").path("number").asString());
            product.put("commercialStart", item.path("currentVersion").path("commercialStart").asString(null));
            names.add("%s (%s, version %s)".formatted(product.get("name").asString(), product.get("code").asString(),
                    product.get("version").asString()));
        }
        ObjectNode data = json.createObjectNode();
        data.set("products", products);
        String summary = names.isEmpty()
                ? (query == null ? "Aucun produit publié." : "Aucun produit publié ne correspond à « " + query + " ».")
                : names.size() + (names.size() == 1 ? " produit publié : " : " produits publiés : ")
                        + String.join(", ", names) + ".";
        return ToolResults.success(summary, data);
    }

    McpSchema.CallToolResult productDetails(CallContext call, Map<String, Object> arguments) {
        String code = Arguments.requiredString(arguments, "productCode");
        String version = Arguments.optionalString(arguments, "version");
        Optional<ObjectNode> offer = version == null ? publishedOffer(call, code) : Optional.of(offer(call, code, version));
        if (offer.isEmpty()) {
            return ToolResults.invalid("aucun produit publié de code « " + code + " » ; cherchez-le avec"
                    + " search_products.");
        }
        return ToolResults.success(describe(offer.get(), offer.get().path("coverages")), offer.get());
    }

    /** Offre de la version en vente d'un produit, sans liens, avec ses garanties ; vide s'il n'est pas publié. */
    public Optional<ObjectNode> publishedOffer(CallContext call, String code) {
        return currentVersion(call, code).map(version -> offer(call, code, version));
    }

    private ObjectNode offer(CallContext call, String code, String version) {
        JsonNode offer = core.get(
                        call,
                        PRODUCTS + "/" + CoreClient.segment(code) + "/versions/" + CoreClient.segment(version)
                                + "/offer",
                        Map.of())
                .body();
        ObjectNode data = ((ObjectNode) offer.deepCopy());
        data.remove("_links");
        data.set("coverages", coverages(offer));
        return data;
    }

    private Optional<String> currentVersion(CallContext call, String code) {
        for (JsonNode item : core.get(call, PRODUCTS, Map.of("limit", "200")).body().path("items")) {
            if (item.path("code").asString().equals(code)) {
                return Optional.of(item.path("currentVersion").path("number").asString());
            }
        }
        return Optional.empty();
    }

    /** Garanties de toutes les formules, chacune une fois, avec les formules qui l'incluent ou la proposent. */
    private ArrayNode coverages(JsonNode offer) {
        Map<String, ObjectNode> byCode = new LinkedHashMap<>();
        for (JsonNode plan : offer.path("plans")) {
            for (JsonNode coverage : plan.path("coverages")) {
                ObjectNode entry = byCode.computeIfAbsent(coverage.path("code").asString(), code -> {
                    ObjectNode created = json.createObjectNode();
                    created.put("code", code);
                    created.put("name", coverage.path("name").asString());
                    created.put("mandatoryByLaw", coverage.path("mandatoryByLaw").asBoolean(false));
                    created.putArray("includedIn");
                    created.putArray("optionalIn");
                    return created;
                });
                ((ArrayNode) entry.get(coverage.path("included").asBoolean(false) ? "includedIn" : "optionalIn"))
                        .add(plan.path("code").asString());
            }
        }
        ArrayNode list = json.createArrayNode();
        byCode.values().forEach(list::add);
        return list;
    }

    private static String describe(JsonNode offer, JsonNode coverages) {
        List<String> plans = new ArrayList<>();
        offer.path("plans").forEach(plan -> plans.add(plan.path("name").asString()));
        List<String> guarantees = new ArrayList<>();
        coverages.forEach(coverage -> guarantees.add(coverage.path("name").asString()
                + (coverage.path("mandatoryByLaw").asBoolean() ? " (obligatoire par la loi)" : "")));
        int questions = offer.path("questionnaire").path("questions").size();
        String declaration = questions > 0
                ? "Devis par questionnaire (" + questions + (questions == 1 ? " question)." : " questions).")
                : "Variables à saisir : " + offer.path("variables").size() + ".";
        return "%s, version %s (%s) : %d %s : %s. Garanties : %s. %s".formatted(
                offer.path("productName").asString(),
                offer.path("versionNumber").asString(),
                offer.path("currency").asString(),
                plans.size(),
                plans.size() == 1 ? "formule" : "formules",
                String.join(", ", plans),
                String.join(", ", guarantees),
                declaration);
    }

    private static boolean matches(JsonNode item, String query) {
        String text = plain(item.path("name").asString() + " " + item.path("code").asString());
        for (String word : plain(query).split("\\s+")) {
            if (!word.isEmpty() && !text.contains(word)) {
                return false;
            }
        }
        return true;
    }

    private static String plain(String text) {
        return Normalizer.normalize(text, Normalizer.Form.NFD)
                .replaceAll("\\p{M}", "")
                .toLowerCase(Locale.ROOT);
    }
}
