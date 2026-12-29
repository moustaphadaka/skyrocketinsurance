package com.skyrocket.gateway.tool;

import com.skyrocket.gateway.core.CoreClient;
import io.modelcontextprotocol.server.McpServerFeatures.SyncToolSpecification;
import io.modelcontextprotocol.spec.McpSchema;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/** Contrat émis et attestation d'assurance, en lecture : l'émission reste faite par un utilisateur. */
@Configuration(proxyBeanMethods = false)
public class PolicyTools {

    static final String POLICIES = "/api/v1/policies";

    static final Map<String, String> POLICY_STATUS = Map.of("IN_FORCE", "en vigueur", "EXPIRED", "expiré");

    static final Map<String, String> ATTESTATION_STATUS = Map.of(
            "VALID", "valide",
            "NOT_YET_VALID", "pas encore en vigueur",
            "EXPIRED", "expirée",
            "REVOKED", "annulée");

    static final Map<String, String> DOCUMENT_KIND = Map.of(
            "POLICY_SCHEDULE", "conditions particulières",
            "INVOICE", "quittance",
            "ATTESTATION", "attestation");

    private final CoreClient core;
    private final ObjectMapper json;

    public PolicyTools(CoreClient core, ObjectMapper json) {
        this.core = core;
        this.json = json;
    }

    @Bean
    List<SyncToolSpecification> policyToolSpecifications() {
        Map<String, Object> policyId = Map.of("policyId", Schemas.uuid("Identifiant du contrat (champ policy d'un"
                + " devis émis)."));
        return List.of(
                ToolSpec.read(
                                "get_policy",
                                "Lire un contrat",
                                "Contrat émis : état, client, produit, formule, période couverte, prime et documents"
                                        + " (conditions particulières, quittance, attestation).",
                                Schemas.object(policyId, List.of("policyId")),
                                "getPolicy")
                        .toSpecification(this::policy),
                ToolSpec.read(
                                "get_attestation",
                                "Lire l'attestation",
                                "Attestation d'assurance d'un contrat : état, assuré, véhicule, période et lien de"
                                        + " vérification publique (celui du QR code), à donner au client.",
                                Schemas.object(policyId, List.of("policyId")),
                                "getPolicyAttestation")
                        .toSpecification(this::attestation));
    }

    McpSchema.CallToolResult policy(CallContext call, Map<String, Object> arguments) {
        JsonNode policy = core.get(call, POLICIES + "/" + Arguments.uuid(arguments, "policyId"), Map.of()).body();
        ObjectNode data = json.createObjectNode();
        for (String field : List.of("id", "number", "status", "quote", "party", "product", "plan", "options",
                "startsAt", "endsOn", "termMonths", "issuedAt")) {
            if (policy.hasNonNull(field)) {
                data.set(field, policy.get(field));
            }
        }
        data.set("premium", policy.path("total"));
        ArrayNode documents = data.putArray("documents");
        List<String> names = new ArrayList<>();
        for (JsonNode document : policy.path("documents")) {
            ObjectNode item = documents.addObject();
            item.set("kind", document.path("kind"));
            item.set("fileName", document.path("fileName"));
            item.set("createdAt", document.path("createdAt"));
            names.add(DOCUMENT_KIND.getOrDefault(document.path("kind").asString(), document.path("kind").asString()));
        }
        String status = policy.path("status").asString();
        StringBuilder text = new StringBuilder("Contrat ")
                .append(policy.path("number").asString()).append(' ')
                .append(POLICY_STATUS.getOrDefault(status, status))
                .append(" pour ").append(policy.path("party").path("displayName").asString())
                .append(" : ").append(policy.path("product").path("name").asString())
                .append(' ').append(policy.path("product").path("version").asString())
                .append(", formule ").append(policy.path("plan").asString())
                .append(", du ").append(day(policy.path("startsAt").asString()))
                .append(" au ").append(policy.path("endsOn").asString())
                .append(" (").append(policy.path("termMonths").asInt()).append(" mois)")
                .append(", prime totale ").append(Amounts.format(policy.path("total"))).append('.');
        if (!names.isEmpty()) {
            text.append(" Documents : ").append(String.join(", ", names)).append('.');
        }
        text.append(" Attestation et lien de vérification : get_attestation.");
        return ToolResults.success(text.toString(), data);
    }

    McpSchema.CallToolResult attestation(CallContext call, Map<String, Object> arguments) {
        JsonNode attestation = core.get(
                        call, POLICIES + "/" + Arguments.uuid(arguments, "policyId") + "/attestation", Map.of())
                .body();
        ObjectNode data = json.createObjectNode();
        for (String field : List.of("number", "status", "policy", "holder", "plate", "product", "startsAt", "endsOn",
                "insurer", "issuedAt", "revokedAt", "revocationReason", "verificationUrl")) {
            if (attestation.hasNonNull(field)) {
                data.set(field, attestation.get(field));
            }
        }
        String status = attestation.path("status").asString();
        StringBuilder text = new StringBuilder("Attestation ")
                .append(attestation.path("number").asString()).append(' ')
                .append(ATTESTATION_STATUS.getOrDefault(status, status));
        if (attestation.hasNonNull("revocationReason")) {
            text.append(" (").append(attestation.get("revocationReason").asString()).append(')');
        }
        text.append(" : ").append(attestation.path("holder").asString());
        if (attestation.hasNonNull("plate")) {
            text.append(", véhicule ").append(attestation.get("plate").asString());
        }
        text.append(", ").append(attestation.path("product").asString())
                .append(", du ").append(day(attestation.path("startsAt").asString()))
                .append(" au ").append(attestation.path("endsOn").asString())
                .append(", assureur ").append(attestation.path("insurer").asString())
                .append(". Vérification publique (QR code de l'attestation) : ")
                .append(attestation.path("verificationUrl").asString());
        return ToolResults.success(text.toString(), data);
    }

    /** Jour d'une date-heure ISO ; les pays servis (GN, SN, CI) sont à l'heure UTC. */
    private static String day(String instant) {
        return instant.length() >= 10 ? instant.substring(0, 10) : instant;
    }
}
