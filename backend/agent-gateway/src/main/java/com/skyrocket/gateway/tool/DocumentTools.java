package com.skyrocket.gateway.tool;

import com.skyrocket.gateway.core.CoreClient;
import io.modelcontextprotocol.server.McpServerFeatures.SyncToolSpecification;
import io.modelcontextprotocol.spec.McpSchema;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * Pièces du dossier d'un devis : ce qui est exigé, déposé, validé ou à refaire, avec la consigne au client. Les valeurs
 * lues sur les pièces (numéros, noms) ne sont pas rendues à l'agent ; le dépôt et la décision restent dans l'application.
 */
@Configuration(proxyBeanMethods = false)
public class DocumentTools {

    static final List<String> TYPES = List.of("IDENTITY", "DRIVING_LICENCE", "VEHICLE_REGISTRATION", "VEHICLE_PHOTO");

    static final Map<String, String> STATUS = Map.of(
            "PENDING", "En attente de lecture",
            "VALIDATED", "Validée",
            "REJECTED", "Refusée",
            "TO_REVIEW", "À vérifier par un agent",
            "SUPERSEDED", "Remplacée");

    static final String UPLOAD = " Les pièces se déposent dans l'application SkyRocket (photo ou fichier).";

    private final CoreClient core;
    private final ObjectMapper json;

    public DocumentTools(CoreClient core, ObjectMapper json) {
        this.core = core;
        this.json = json;
    }

    @Bean
    List<SyncToolSpecification> documentToolSpecifications() {
        Map<String, Object> quoteId = Map.of("quoteId", Schemas.uuid("Identifiant du devis."));
        Map<String, Object> status = new LinkedHashMap<>(quoteId);
        status.put("type", Schemas.enumeration("Type de pièce, pour n'en voir qu'une : pièce d'identité, permis,"
                + " carte grise ou photo du véhicule.", TYPES));
        return List.of(
                ToolSpec.read(
                                "list_required_documents",
                                "Pièces exigées",
                                "Pièces que le produit exige pour ce devis, celles déjà déposées avec leur état, et"
                                        + " ce qui manque encore. Le dépôt se fait dans l'application.",
                                Schemas.object(quoteId, List.of("quoteId")),
                                "getQuoteDocuments")
                        .toSpecification(this::required),
                ToolSpec.read(
                                "get_document_status",
                                "État d'une pièce",
                                "État de chaque pièce déposée (ou d'un type de pièce) : décision, consigne à"
                                        + " transmettre au client, contrôles en échec. Ne rend pas les valeurs lues sur"
                                        + " la pièce.",
                                Schemas.object(status, List.of("quoteId")),
                                "getQuoteDocuments")
                        .toSpecification(this::status));
    }

    McpSchema.CallToolResult required(CallContext call, Map<String, Object> arguments) {
        JsonNode folder = documents(call, arguments);
        ObjectNode data = json.createObjectNode();
        data.put("complete", folder.path("complete").asBoolean());
        if (folder.hasNonNull("policy")) {
            data.set("policy", folder.get("policy"));
        }
        ArrayNode requirements = data.putArray("requirements");
        ArrayNode missing = data.putArray("missing");
        int required = 0;
        List<String> deposited = new ArrayList<>();
        List<String> missingLabels = new ArrayList<>();
        List<String> redo = new ArrayList<>();
        for (JsonNode requirement : folder.path("requirements")) {
            ObjectNode item = requirements.addObject();
            item.set("type", requirement.path("type"));
            item.set("label", requirement.path("label"));
            item.put("required", requirement.path("required").asBoolean());
            String label = requirement.path("label").asString();
            if (requirement.path("required").asBoolean()) {
                required++;
            }
            JsonNode piece = requirement.path("piece");
            if (piece.isObject()) {
                String state = piece.path("status").asString();
                item.put("status", state);
                if (piece.hasNonNull("instruction")) {
                    item.set("instruction", piece.get("instruction"));
                }
                deposited.add(label + " : " + STATUS.getOrDefault(state, state));
                if ("REJECTED".equals(state)) {
                    redo.add(label + (piece.hasNonNull("instruction")
                            ? " (" + piece.get("instruction").asString() + ")"
                            : ""));
                }
            } else if (requirement.path("required").asBoolean()) {
                ObjectNode absent = missing.addObject();
                absent.set("type", requirement.path("type"));
                absent.set("label", requirement.path("label"));
                missingLabels.add(label);
            }
        }
        if (!folder.hasNonNull("policy")) {
            return ToolResults.success("Ce produit n'exige aucune pièce pour ce devis.", data);
        }
        StringBuilder text = new StringBuilder()
                .append(required).append(required > 1 ? " pièces exigées, " : " pièce exigée, ")
                .append(deposited.isEmpty()
                        ? "aucune déposée"
                        : deposited.size() + (deposited.size() > 1 ? " déposées (" : " déposée (")
                                + String.join(", ", deposited) + ")");
        if (!missingLabels.isEmpty()) {
            text.append(" ; il manque : ").append(String.join(", ", missingLabels));
        }
        if (!redo.isEmpty()) {
            text.append(" ; à refaire : ").append(String.join(", ", redo));
        }
        text.append('.');
        text.append(folder.path("complete").asBoolean() ? " Dossier complet." : UPLOAD);
        return ToolResults.success(text.toString(), data);
    }

    McpSchema.CallToolResult status(CallContext call, Map<String, Object> arguments) {
        String type = Arguments.optionalString(arguments, "type");
        if (type != null && !TYPES.contains(type)) {
            throw new IllegalArgumentException("type doit valoir " + String.join(", ", TYPES) + ".");
        }
        JsonNode folder = documents(call, arguments);
        ObjectNode data = json.createObjectNode();
        ArrayNode pieces = data.putArray("pieces");
        List<String> lines = new ArrayList<>();
        for (JsonNode requirement : folder.path("requirements")) {
            if (type != null && !type.equals(requirement.path("type").asString())) {
                continue;
            }
            String label = requirement.path("label").asString();
            JsonNode piece = requirement.path("piece");
            ObjectNode item = pieces.addObject();
            item.set("type", requirement.path("type"));
            item.set("label", requirement.path("label"));
            item.put("required", requirement.path("required").asBoolean());
            if (!piece.isObject()) {
                item.put("status", "MISSING");
                lines.add(label + " : pas encore déposée.");
                continue;
            }
            String state = piece.path("status").asString();
            for (String field : List.of("id", "status", "fileName", "uploadedAt", "decidedAt", "decidedBy",
                    "instruction", "reason")) {
                if (piece.hasNonNull(field)) {
                    item.set(field, piece.get(field));
                }
            }
            ArrayNode checks = item.putArray("checks");
            List<String> failed = new ArrayList<>();
            for (JsonNode check : piece.path("checks")) {
                ObjectNode copy = checks.addObject();
                copy.set("code", check.path("code"));
                copy.set("outcome", check.path("outcome"));
                if (check.hasNonNull("message")) {
                    copy.set("message", check.get("message"));
                }
                if (!"PASSED".equals(check.path("outcome").asString()) && check.hasNonNull("message")) {
                    failed.add(check.get("message").asString());
                }
            }
            StringBuilder line = new StringBuilder(label).append(" : ").append(STATUS.getOrDefault(state, state));
            if (piece.hasNonNull("instruction")) {
                line.append(" ; consigne au client : ").append(piece.get("instruction").asString());
            }
            if (!failed.isEmpty()) {
                line.append(" ; contrôles en échec ou incertains : ").append(String.join(" ", failed));
            }
            lines.add(line.toString().endsWith(".") ? line.toString() : line + ".");
        }
        if (lines.isEmpty()) {
            return ToolResults.success(type == null
                    ? "Ce produit n'exige aucune pièce pour ce devis."
                    : "Ce dossier n'exige pas de pièce de type " + type + ".", data);
        }
        return ToolResults.success(String.join(" ", lines), data);
    }

    private JsonNode documents(CallContext call, Map<String, Object> arguments) {
        return core.get(call, QuoteTools.QUOTES + "/" + Arguments.uuid(arguments, "quoteId") + "/documents", Map.of())
                .body();
    }
}
