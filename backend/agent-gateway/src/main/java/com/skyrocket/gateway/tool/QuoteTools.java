package com.skyrocket.gateway.tool;

import com.skyrocket.gateway.core.CoreClient;
import com.skyrocket.gateway.core.CoreProblem;
import com.skyrocket.gateway.core.CoreResponse;
import io.modelcontextprotocol.server.McpServerFeatures.SyncToolSpecification;
import io.modelcontextprotocol.spec.McpSchema;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * Outils devis : créer un brouillon, le lire, compléter le risque, tarifer et comparer les formules. Aucun n'engage le
 * client ni l'assureur : émettre, faire accepter, encaisser et émettre le contrat restent faits par un utilisateur dans
 * l'application (outils high et critical reportés au P1).
 */
@Configuration(proxyBeanMethods = false)
public class QuoteTools {

    static final String QUOTES = "/api/v1/quotes";

    static final String NO_COMMITMENT = " Aucune obligation pour le client, rien n'est émis.";

    static final String STALE = "Le devis a été modifié entre-temps : relisez le devis (get_quote) pour voir sa version"
            + " actuelle, puis recommencez.";

    /** Liens d'action du cœur que l'agent peut suivre, et l'outil qui le fait. */
    static final Map<String, String> AGENT_ACTIONS =
            Map.of("update", "update_quote_risk", "price", "price_quote", "compare", "compare_plans");

    /** Liens qui ne sont pas des actions. */
    static final List<String> NOT_ACTIONS =
            List.of("self", "party", "history", "revisions", "supersededBy", "evidence", "policy", "documents");

    static final Map<String, String> STATUS = Map.ofEntries(
            Map.entry("DRAFT", "brouillon"),
            Map.entry("PRICED", "tarifé"),
            Map.entry("REFERRED", "renvoyé à un souscripteur"),
            Map.entry("DECLINED", "refusé par les règles de souscription"),
            Map.entry("ISSUED", "émis"),
            Map.entry("ACCEPTED", "accepté par le client"),
            Map.entry("TRANSFERRED", "transmis"),
            Map.entry("READY_TO_BIND", "payé, prêt pour l'émission du contrat"),
            Map.entry("BOUND", "contrat émis"),
            Map.entry("EXPIRED", "expiré"),
            Map.entry("SUPERSEDED", "remplacé par une révision"),
            Map.entry("CANCELLED", "annulé"));

    private final CoreClient core;
    private final ObjectMapper json;

    public QuoteTools(CoreClient core, ObjectMapper json) {
        this.core = core;
        this.json = json;
    }

    @Bean
    List<SyncToolSpecification> quoteToolSpecifications() {
        Map<String, Object> quoteId = Map.of("quoteId", Schemas.uuid("Identifiant du devis (id rendu par create_quote)."));
        Map<String, Object> risk = new LinkedHashMap<>();
        risk.put("plan", Schemas.string("Code d'une formule de l'offre (get_product_details)."));
        risk.put("options", Schemas.strings("Garanties optionnelles de la formule demandées (codes)."));
        risk.put("inputs", Schemas.free("Valeur de chaque variable tarifaire, pour une version sans questionnaire."));
        risk.put("answers", Schemas.free("Réponse à chaque question du questionnaire (nombre, texte, booléen, date"
                + " AAAA-MM-JJ ou valeur d'option), pour une version à questionnaire."));
        risk.put("effectiveDate", Schemas.date("Date d'effet souhaitée, AAAA-MM-JJ."));
        Map<String, Object> create = new LinkedHashMap<>();
        create.put("partyId", Schemas.uuid("Identifiant du client (find_customer ou create_customer)."));
        create.put("productCode", Schemas.string("Code du produit, par exemple AUTO-PART-GN."));
        create.put("version", Schemas.string("Version en vente du produit : le champ versionNumber de get_product_details, par exemple 0.1."));
        create.putAll(risk);
        create.put("idempotencyKey", Schemas.idempotencyKey());
        Map<String, Object> update = new LinkedHashMap<>(quoteId);
        update.putAll(risk);
        Map<String, Object> price = new LinkedHashMap<>(quoteId);
        price.put("idempotencyKey", Schemas.idempotencyKey());
        return List.of(
                ToolSpec.low(
                                "create_quote",
                                "Créer un devis",
                                "Crée un devis en brouillon pour un client, sur une formule d'un produit publié, avec les"
                                        + " réponses connues du questionnaire (ou les variables). Tarifez-le ensuite avec"
                                        + " price_quote." + NO_COMMITMENT,
                                Schemas.object(create, List.of("partyId", "productCode", "version", "plan", "effectiveDate")),
                                "createQuote",
                                true)
                        .toSpecification(this::create),
                ToolSpec.read(
                                "get_quote",
                                "Lire un devis",
                                "État, formule, réponses, prime et règles déclenchées d'un devis, et les actions"
                                        + " possibles (outils de l'agent, ou à faire par un utilisateur).",
                                Schemas.object(quoteId, List.of("quoteId")),
                                "getQuote")
                        .toSpecification(this::read),
                ToolSpec.low(
                                "update_quote_risk",
                                "Compléter le risque d'un devis",
                                "Modifie un devis en brouillon ou tarifé : formule, options, date d'effet, réponses ou"
                                        + " variables. Seuls les champs donnés changent ; les réponses données remplacent"
                                        + " les anciennes une à une. Le devis est relu juste avant : une modification"
                                        + " faite entre-temps n'est jamais écrasée. Relancez price_quote ensuite."
                                        + NO_COMMITMENT,
                                Schemas.object(update, List.of("quoteId")),
                                "updateQuote",
                                false)
                        .toSpecification(this::update),
                ToolSpec.low(
                                "price_quote",
                                "Tarifer un devis",
                                "Calcule la prime du devis (taxes et frais compris, en devise locale) et applique les"
                                        + " règles de souscription : le devis peut être renvoyé à un souscripteur ou"
                                        + " refusé, avec le message de la règle." + NO_COMMITMENT,
                                Schemas.object(price, List.of("quoteId")),
                                "priceQuote",
                                true)
                        .toSpecification(this::price),
                ToolSpec.read(
                                "compare_plans",
                                "Comparer les formules",
                                "Prime de chaque formule du produit pour le même risque, sans modifier le devis.",
                                Schemas.object(quoteId, List.of("quoteId")),
                                "compareQuotePlans")
                        .toSpecification(this::compare));
    }

    McpSchema.CallToolResult create(CallContext call, Map<String, Object> arguments) {
        ObjectNode input = json.createObjectNode();
        input.put("partyId", Arguments.uuid(arguments, "partyId"));
        input.put("productCode", Arguments.requiredString(arguments, "productCode"));
        input.put("versionNumber", Arguments.requiredString(arguments, "version"));
        input.put("plan", Arguments.requiredString(arguments, "plan"));
        input.put("effectiveDate", Arguments.requiredString(arguments, "effectiveDate"));
        List<String> options = Arguments.optionalStrings(arguments, "options");
        ArrayNode list = input.putArray("options");
        if (options != null) {
            options.forEach(list::add);
        }
        input.set("inputs", json.valueToTree(orEmpty(Arguments.optionalObject(arguments, "inputs"))));
        input.set("answers", json.valueToTree(orEmpty(Arguments.optionalObject(arguments, "answers"))));
        JsonNode quote = core.post(call, QUOTES, input, Arguments.idempotencyKey(arguments)).body();
        return ToolResults.success(describe(quote, "créé"), view(quote));
    }

    McpSchema.CallToolResult read(CallContext call, Map<String, Object> arguments) {
        JsonNode quote = core.get(call, path(arguments), Map.of()).body();
        return ToolResults.success(describe(quote, null), view(quote));
    }

    McpSchema.CallToolResult update(CallContext call, Map<String, Object> arguments) {
        String path = path(arguments);
        CoreResponse current = core.get(call, path, Map.of());
        JsonNode quote = current.body();
        ObjectNode input = json.createObjectNode();
        input.put("partyId", quote.path("party").path("id").asString());
        input.put("productCode", quote.path("product").path("code").asString());
        input.put("versionNumber", quote.path("product").path("version").asString());
        String plan = Arguments.optionalString(arguments, "plan");
        input.put("plan", plan == null ? quote.path("plan").asString() : plan);
        String effective = Arguments.optionalString(arguments, "effectiveDate");
        input.put("effectiveDate", effective == null ? quote.path("effectiveDate").asString() : effective);
        List<String> options = Arguments.optionalStrings(arguments, "options");
        input.set("options", options == null ? quote.path("options").deepCopy() : json.valueToTree(options));
        input.set("inputs", merge(quote.path("inputs"), Arguments.optionalObject(arguments, "inputs")));
        input.set("answers", merge(quote.path("answers"), Arguments.optionalObject(arguments, "answers")));
        JsonNode updated;
        try {
            updated = core.put(call, path, input, current.etag()).body();
        } catch (CoreProblem problem) {
            return ToolResults.error(problem, problem.status() == 412 ? STALE : null);
        }
        return ToolResults.success(describe(updated, "modifié"), view(updated));
    }

    McpSchema.CallToolResult price(CallContext call, Map<String, Object> arguments) {
        String path = path(arguments);
        String key = Arguments.idempotencyKey(arguments);
        CoreResponse current = core.get(call, path, Map.of());
        JsonNode priced;
        try {
            priced = core.post(call, path + "/pricing", null, key, current.etag()).body();
        } catch (CoreProblem problem) {
            return ToolResults.error(problem, problem.status() == 412 ? STALE : null);
        }
        return ToolResults.success(describe(priced, null), view(priced));
    }

    McpSchema.CallToolResult compare(CallContext call, Map<String, Object> arguments) {
        JsonNode comparison = core.post(call, path(arguments) + "/plan-comparisons", null, UUID.randomUUID().toString())
                .body();
        ArrayNode plans = json.createArrayNode();
        List<String> lines = new ArrayList<>();
        for (JsonNode item : comparison.path("items")) {
            ObjectNode plan = plans.addObject();
            plan.put("plan", item.path("plan").asString());
            plan.put("name", item.path("name").asString());
            JsonNode total = item.path("price").path("total");
            if (total.has("amount")) {
                plan.set("premium", total);
                lines.add(item.path("name").asString() + " : " + Amounts.format(total));
            } else {
                plan.put("error", item.path("error").asString(""));
                lines.add(item.path("name").asString() + " : non tarifable (" + item.path("error").asString("") + ")");
            }
        }
        ObjectNode data = json.createObjectNode();
        data.set("plans", plans);
        String summary = lines.isEmpty()
                ? "Aucune formule à comparer."
                : lines.size() + " formules comparées : " + String.join(" ; ", lines) + ".";
        return ToolResults.success(summary, data);
    }

    private static String path(Map<String, Object> arguments) {
        return QUOTES + "/" + Arguments.uuid(arguments, "quoteId");
    }

    private static Map<String, Object> orEmpty(Map<String, Object> value) {
        return value == null ? Map.of() : value;
    }

    /** Valeurs actuelles, remplacées une à une par celles données (null efface une réponse). */
    private JsonNode merge(JsonNode current, Map<String, Object> given) {
        ObjectNode merged = current.isObject() ? ((ObjectNode) current.deepCopy()) : json.createObjectNode();
        if (given != null) {
            given.forEach((name, value) -> merged.set(name, json.valueToTree(value)));
        }
        return merged;
    }

    /** Données utiles d'un devis : identité, état, prime, règles, et actions séparées agent / utilisateur. */
    private ObjectNode view(JsonNode quote) {
        ObjectNode data = json.createObjectNode();
        for (String field : List.of("id", "number", "revision", "reference", "status", "party", "product", "plan",
                "options", "inputs", "answers", "effectiveDate", "validUntil", "rules", "referral", "policy")) {
            if (quote.hasNonNull(field)) {
                data.set(field, quote.get(field));
            }
        }
        if (quote.path("total").has("amount")) {
            data.set("premium", quote.get("total"));
        }
        if (quote.hasNonNull("price")) {
            ObjectNode price = json.createObjectNode();
            for (String field : List.of("coverages", "invoice", "termMonths", "schedule")) {
                if (quote.path("price").hasNonNull(field)) {
                    price.set(field, quote.path("price").get(field));
                }
            }
            data.set("price", price);
        }
        ArrayNode actions = data.putArray("actions");
        ArrayNode userActions = data.putArray("userActions");
        for (var link : quote.path("_links").properties()) {
            if (AGENT_ACTIONS.containsKey(link.getKey())) {
                actions.add(AGENT_ACTIONS.get(link.getKey()));
            } else if (!NOT_ACTIONS.contains(link.getKey())) {
                userActions.add(link.getKey());
            }
        }
        return data;
    }

    private static String describe(JsonNode quote, String verb) {
        StringBuilder text = new StringBuilder("Devis ").append(quote.path("reference").asString());
        String status = STATUS.getOrDefault(quote.path("status").asString(), quote.path("status").asString());
        text.append(verb == null ? " " + status : " " + verb + " (" + status + ")");
        text.append(" pour ").append(quote.path("party").path("displayName").asString());
        text.append(" : ").append(quote.path("product").path("name").asString())
                .append(" ").append(quote.path("product").path("version").asString())
                .append(", formule ").append(quote.path("plan").asString());
        if (quote.path("total").has("amount")) {
            text.append(", prime totale ").append(Amounts.format(quote.get("total")));
            int months = quote.path("price").path("termMonths").asInt(0);
            if (months > 0) {
                text.append(" pour ").append(months).append(" mois");
            }
        }
        text.append('.');
        for (JsonNode rule : quote.path("rules")) {
            String effect = switch (rule.path("effect").asString()) {
                case "EXCLUSION" -> "Exclusion";
                case "REFERRAL" -> "Renvoi à un souscripteur";
                default -> "Avertissement";
            };
            text.append(' ').append(effect).append(" : ").append(rule.path("message").asString()).append('.');
        }
        List<String> agent = new ArrayList<>();
        List<String> user = new ArrayList<>();
        for (var link : quote.path("_links").properties()) {
            if (AGENT_ACTIONS.containsKey(link.getKey())) {
                agent.add(AGENT_ACTIONS.get(link.getKey()));
            } else if (!NOT_ACTIONS.contains(link.getKey())) {
                user.add(link.getKey());
            }
        }
        if (!agent.isEmpty()) {
            text.append(" Suite possible : ").append(String.join(", ", agent)).append('.');
        }
        if (!user.isEmpty()) {
            text.append(" À faire par un utilisateur dans l'application : ")
                    .append(String.join(", ", user))
                    .append('.');
        }
        return text.toString();
    }
}
