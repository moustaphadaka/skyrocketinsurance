package com.skyrocket.core.docai.policy;

import com.skyrocket.core.docai.DocumentType;
import com.skyrocket.core.docai.checks.CheckCode;
import java.io.InputStream;
import java.time.Duration;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Lecture d'une politique de décision JSON :
 * {@code {code, version, reviewDelay?, auditRate?, products[], plateQuestion?, fiscalPowerVariable?, documents[{type,
 * required, minConfidence,
 * minLongSide, minSharpness, licenceCategory?, checks{CODE: BLOCKING|REVIEW}}]}}. Une politique invalide est refusée
 * ({@link IllegalArgumentException}, message en français).
 */
public final class DecisionPolicyReader {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private DecisionPolicyReader() {
    }

    public static DecisionPolicy read(InputStream in) {
        JsonNode root = JSON.readTree(in);
        String code = text(root, "code", true);
        String version = text(root, "version", true);
        List<String> products = new ArrayList<>();
        for (JsonNode product : array(root, "products", code)) {
            products.add(product.asString());
        }
        if (products.isEmpty()) {
            throw invalid(code, "aucun produit");
        }
        List<DocumentRule> documents = new ArrayList<>();
        Set<DocumentType> seen = EnumSet.noneOf(DocumentType.class);
        for (JsonNode document : array(root, "documents", code)) {
            DocumentRule rule = rule(code, document);
            if (!seen.add(rule.type())) {
                throw invalid(code, "pièce en double : " + rule.type());
            }
            documents.add(rule);
        }
        if (documents.isEmpty()) {
            throw invalid(code, "aucune pièce");
        }
        return new DecisionPolicy(code, version, products, text(root, "plateQuestion", false),
                text(root, "fiscalPowerVariable", false), documents, reviewDelay(code, root), auditRate(code, root));
    }

    /** Délai de revue ISO-8601 de 1 heure à 30 jours ; 72 heures s'il est absent. */
    private static Duration reviewDelay(String code, JsonNode root) {
        String text = text(root, "reviewDelay", false);
        if (text == null) {
            return DecisionPolicy.DEFAULT_REVIEW_DELAY;
        }
        Duration delay;
        try {
            delay = Duration.parse(text);
        } catch (DateTimeParseException e) {
            throw invalid(code, "reviewDelay n'est pas une durée ISO-8601 (" + text + ")");
        }
        if (delay.compareTo(Duration.ofHours(1)) < 0 || delay.compareTo(Duration.ofDays(30)) > 0) {
            throw invalid(code, "reviewDelay doit être compris entre PT1H et P30D (" + text + ")");
        }
        return delay;
    }

    /** Part des validations automatiques auditées, de 0 à 1 ; 0 si elle est absente. */
    private static double auditRate(String code, JsonNode root) {
        double rate = root.path("auditRate").asDouble(0);
        if (rate < 0 || rate > 1) {
            throw invalid(code, "auditRate doit être compris entre 0 et 1 (" + rate + ")");
        }
        return rate;
    }

    private static DocumentRule rule(String code, JsonNode node) {
        String typeName = text(node, "type", true);
        DocumentType type;
        try {
            type = DocumentType.valueOf(typeName);
        } catch (IllegalArgumentException e) {
            throw invalid(code, "type de pièce inconnu : " + typeName);
        }
        double minConfidence = node.path("minConfidence").asDouble(0.8);
        if (minConfidence < 0 || minConfidence > 1) {
            throw invalid(code, "minConfidence doit être compris entre 0 et 1 (" + type + ")");
        }
        int minLongSide = node.path("minLongSide").asInt(0);
        double minSharpness = node.path("minSharpness").asDouble(0);
        if (minLongSide < 0 || minSharpness < 0) {
            throw invalid(code, "seuils de qualité négatifs (" + type + ")");
        }
        Map<CheckCode, Severity> checks = new EnumMap<>(CheckCode.class);
        JsonNode checkNodes = node.path("checks");
        for (String name : checkNodes.propertyNames()) {
            CheckCode check;
            Severity severity;
            try {
                check = CheckCode.valueOf(name);
            } catch (IllegalArgumentException e) {
                throw invalid(code, "contrôle inconnu : " + name + " (" + type + ")");
            }
            try {
                severity = Severity.valueOf(checkNodes.get(name).asString());
            } catch (IllegalArgumentException e) {
                throw invalid(code, "gravité inconnue pour " + name + " (" + type + ")");
            }
            checks.put(check, severity);
        }
        String licenceCategory = text(node, "licenceCategory", false);
        if (checks.containsKey(CheckCode.LICENCE_CATEGORY) && licenceCategory == null) {
            throw invalid(code, "licenceCategory est requis avec le contrôle LICENCE_CATEGORY (" + type + ")");
        }
        return new DocumentRule(type, node.path("required").asBoolean(false), minConfidence, minLongSide, minSharpness,
                licenceCategory, checks);
    }

    private static String text(JsonNode node, String field, boolean required) {
        JsonNode value = node.get(field);
        if (value == null || value.isNull() || value.asString().isBlank()) {
            if (required) {
                throw new IllegalArgumentException("Politique de décision : champ « " + field + " » requis.");
            }
            return null;
        }
        return value.asString();
    }

    private static JsonNode array(JsonNode node, String field, String code) {
        JsonNode value = node.get(field);
        if (value == null || !value.isArray()) {
            throw invalid(code, "« " + field + " » doit être un tableau");
        }
        return value;
    }

    private static IllegalArgumentException invalid(String code, String reason) {
        return new IllegalArgumentException("Politique de décision " + code + " invalide : " + reason + ".");
    }
}
