package com.skyrocket.core.evidence.internal;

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
 * Empreinte d'une étape : SHA-256, en hexadécimal, du tableau JSON compact {@code [previousHash, tenantId,
 * subjectType, subjectId, sequence, occurredAt, step, subjectLabel, actorSubject, actorName, ip, userAgent, documents,
 * details]}, où {@code occurredAt} est en ISO-8601 UTC à la microseconde, {@code documents} et {@code details} en JSON
 * canonique (clés triées à toute profondeur).
 */
public final class EvidenceHashes {

    /** Empreinte qui précède la première étape d'un dossier. */
    public static final String GENESIS = "0".repeat(64);

    private static final DateTimeFormatter MICROS =
            DateTimeFormatter.ofPattern("uuuu-MM-dd'T'HH:mm:ss.SSSSSS'Z'").withZone(ZoneOffset.UTC);

    private static final JsonMapper JSON =
            JsonMapper.builder().enable(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS).build();

    private EvidenceHashes() {}

    /**
     * @param documentsJson les documents tels que PostgreSQL les restitue ({@code documents::text})
     * @param detailsJson les détails tels que PostgreSQL les restitue ({@code details::text})
     */
    public static String of(
            String previousHash,
            UUID tenantId,
            String subjectType,
            UUID subjectId,
            int sequence,
            Instant occurredAt,
            String step,
            String subjectLabel,
            String actorSubject,
            String actorName,
            String ip,
            String userAgent,
            String documentsJson,
            String detailsJson) {
        ArrayNode fields = JsonNodeFactory.instance.arrayNode();
        fields.add(previousHash);
        fields.add(tenantId.toString());
        fields.add(subjectType);
        fields.add(subjectId.toString());
        fields.add(sequence);
        fields.add(MICROS.format(occurredAt));
        fields.add(step);
        fields.add(subjectLabel);
        fields.add(actorSubject);
        fields.add(actorName);
        fields.add(ip);
        fields.add(userAgent);
        fields.add(canonical(JSON.readTree(documentsJson)));
        fields.add(canonical(JSON.readTree(detailsJson)));
        return sha256(JSON.writeValueAsString(fields));
    }

    /** SHA-256 hexadécimal du JSON canonique (clés triées à toute profondeur) d'un contenu. */
    public static String contentSha256(JsonNode content) {
        return sha256(JSON.writeValueAsString(canonical(content)));
    }

    /** SHA-256 hexadécimal d'un texte en UTF-8. */
    public static String sha256(String text) {
        try {
            return HexFormat.of().formatHex(
                    MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8)));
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
