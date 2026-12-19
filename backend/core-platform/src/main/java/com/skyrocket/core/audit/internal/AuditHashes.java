package com.skyrocket.core.audit.internal;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.JsonNodeFactory;
import tools.jackson.databind.node.ObjectNode;

/**
 * Empreinte d'une entrée : SHA-256, en hexadécimal, du tableau JSON compact
 * {@code [previousHash, sequence, occurredAt, tenantId, actorSubject, actorName, action, objectType,
 * objectId, objectLabel, details]}, où {@code occurredAt} est en ISO-8601 UTC à la microseconde et
 * {@code details} en JSON canonique (clés triées). Le tableau JSON délimite chaque champ sans ambiguïté.
 */
public final class AuditHashes {

    /** Empreinte précédant la première entrée d'une chaîne. */
    public static final String GENESIS = "0".repeat(64);

    private static final DateTimeFormatter MICROS =
            DateTimeFormatter.ofPattern("uuuu-MM-dd'T'HH:mm:ss.SSSSSS'Z'").withZone(ZoneOffset.UTC);

    private static final JsonMapper JSON =
            JsonMapper.builder().enable(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS).build();

    private AuditHashes() {}

    /**
     * @param detailsJson les détails tels que PostgreSQL les restitue ({@code details::text}) : la même
     *     source à l'enregistrement et à la vérification
     */
    public static String of(
            String previousHash,
            long sequence,
            Instant occurredAt,
            UUID tenantId,
            String actorSubject,
            String actorName,
            String action,
            String objectType,
            UUID objectId,
            String objectLabel,
            String detailsJson) {
        ArrayNode fields = JsonNodeFactory.instance.arrayNode();
        fields.add(previousHash);
        fields.add(sequence);
        fields.add(MICROS.format(occurredAt));
        fields.add(tenantId.toString());
        fields.add(actorSubject);
        fields.add(actorName);
        fields.add(action);
        fields.add(objectType);
        fields.add(objectId == null ? null : objectId.toString());
        fields.add(objectLabel);
        fields.add(canonical(JSON.readTree(detailsJson)));
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                    .digest(JSON.writeValueAsString(fields).getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 indisponible", e);
        }
    }

    /** Copie du nœud dont les objets ont leurs clés triées, à toute profondeur. */
    static JsonNode canonical(JsonNode node) {
        if (node.isObject()) {
            ObjectNode sorted = JsonNodeFactory.instance.objectNode();
            List<String> names = new ArrayList<>();
            node.properties().forEach(property -> names.add(property.getKey()));
            names.sort(null);
            names.forEach(name -> sorted.set(name, canonical(node.get(name))));
            return sorted;
        }
        if (node.isArray()) {
            ArrayNode copy = JsonNodeFactory.instance.arrayNode();
            node.forEach(item -> copy.add(canonical(item)));
            return copy;
        }
        return node;
    }
}
