package com.skyrocket.core.docai.claude;

import com.anthropic.client.AnthropicClient;
import com.anthropic.client.okhttp.AnthropicOkHttpClient;
import com.anthropic.core.JsonValue;
import com.anthropic.errors.AnthropicException;
import com.anthropic.models.beta.AnthropicBeta;
import com.anthropic.models.beta.messages.BetaBase64ImageSource;
import com.anthropic.models.beta.messages.BetaCacheControlEphemeral;
import com.anthropic.models.beta.messages.BetaContentBlock;
import com.anthropic.models.beta.messages.BetaContentBlockParam;
import com.anthropic.models.beta.messages.BetaImageBlockParam;
import com.anthropic.models.beta.messages.BetaJsonOutputFormat;
import com.anthropic.models.beta.messages.BetaMessage;
import com.anthropic.models.beta.messages.BetaOutputConfig;
import com.anthropic.models.beta.messages.BetaStopReason;
import com.anthropic.models.beta.messages.BetaTextBlock;
import com.anthropic.models.beta.messages.BetaTextBlockParam;
import com.anthropic.models.beta.messages.MessageCreateParams;
import com.skyrocket.core.docai.DocumentType;
import com.skyrocket.core.docai.DocumentUnderstandingException;
import com.skyrocket.core.docai.DocumentUnderstandingPort;
import com.skyrocket.core.docai.UnderstandingRequest;
import com.skyrocket.core.docai.checks.ExtractedField;
import com.skyrocket.core.docai.checks.Extraction;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Lecture d'une pièce par Claude, SDK Java officiel (ADR-0013) : image normalisée en JPEG, consignes stables en
 * cache, sortie structurée par le schéma du type, effort configuré, repli côté serveur en cas de refus ; aucun outil.
 * Un refus rend une pièce illisible ; une sortie hors schéma ou tronquée, un texte qui n'est pas du JSON ou une
 * erreur du service sont des pannes techniques ({@link DocumentUnderstandingException}) que le worker réessaie.
 */
public class ClaudeDocumentUnderstanding implements DocumentUnderstandingPort {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final BetaStopReason SCHEMA_ENFORCEMENT_FAILED = BetaStopReason.of("schema_enforcement_failed");

    private final AnthropicClient client;
    private final ClaudeProperties properties;

    /** Échoue sans clé d'API : avec {@code provider=claude}, l'application ne démarre pas. */
    public ClaudeDocumentUnderstanding(ClaudeProperties properties) {
        if (properties.apiKey() == null) {
            throw new IllegalStateException(
                    "skyrocket.docai.claude.api-key est requis avec skyrocket.docai.provider=claude");
        }
        this.properties = properties;
        AnthropicOkHttpClient.Builder builder = AnthropicOkHttpClient.builder()
                .apiKey(properties.apiKey())
                .timeout(properties.timeout())
                .maxRetries(properties.maxRetries());
        if (properties.baseUrl() != null) {
            builder.baseUrl(properties.baseUrl());
        }
        this.client = builder.build();
    }

    @Override
    public Extraction read(UnderstandingRequest request) {
        DocumentType type = request.expected();
        BetaMessage message;
        try {
            message = client.beta().messages().create(params(request));
        } catch (AnthropicException failure) {
            throw new DocumentUnderstandingException("Service Claude indisponible : " + failure.getMessage(), failure);
        }
        String model = message.model().asString();
        long input = message.usage().inputTokens();
        long output = message.usage().outputTokens();
        BetaStopReason stop = message.stopReason().orElse(null);
        if (BetaStopReason.REFUSAL.equals(stop)) {
            return Extraction.refused(model, ExtractionPrompt.VERSION, ExtractionSchemas.version(type), input,
                    output);
        }
        if (!BetaStopReason.END_TURN.equals(stop)) {
            throw new DocumentUnderstandingException(SCHEMA_ENFORCEMENT_FAILED.equals(stop)
                    ? "Sortie du modèle hors schéma"
                    : "Lecture interrompue par le modèle (" + (stop == null ? "sans motif" : stop.asString()) + ")");
        }
        String text = null;
        for (BetaContentBlock block : message.content()) {
            text = block.text().map(BetaTextBlock::text).orElse(text);
        }
        if (text == null) {
            throw new DocumentUnderstandingException("Réponse du modèle sans texte");
        }
        return extraction(text, model, type, input, output);
    }

    private MessageCreateParams params(UnderstandingRequest request) {
        DocumentType type = request.expected();
        BetaJsonOutputFormat.Schema.Builder schema = BetaJsonOutputFormat.Schema.builder();
        ExtractionSchemas.forType(type).forEach((key, value) -> schema.putAdditionalProperty(key, JsonValue.from(value)));
        return MessageCreateParams.builder()
                .model(properties.model())
                .maxTokens(properties.maxTokens())
                .systemOfBetaTextBlockParams(List.of(BetaTextBlockParam.builder()
                        .text(ExtractionPrompt.SYSTEM)
                        .cacheControl(BetaCacheControlEphemeral.builder().build())
                        .build()))
                .addUserMessageOfContentBlockParams(List.of(
                        BetaContentBlockParam.ofImage(BetaImageBlockParam.builder()
                                .source(BetaBase64ImageSource.builder()
                                        .mediaType(BetaBase64ImageSource.MediaType.of(request.mediaType()))
                                        .data(Base64.getEncoder().encodeToString(request.image()))
                                        .build())
                                .build()),
                        BetaContentBlockParam.ofText(BetaTextBlockParam.builder()
                                .text(ExtractionPrompt.expected(type))
                                .build())))
                .outputConfig(BetaOutputConfig.builder()
                        .effort(BetaOutputConfig.Effort.of(properties.effort()))
                        .format(BetaJsonOutputFormat.builder().schema(schema.build()).build())
                        .build())
                .fallbacksDefault()
                .addBeta(AnthropicBeta.SERVER_SIDE_FALLBACK_2026_07_01)
                .build();
    }

    /** Zone lue {@code {x, y, width, height}}, ou nulle si absente, incomplète, négative ou vide. */
    private static ExtractedField.Box box(JsonNode node) {
        if (node == null || !node.isObject() || !node.path("x").isNumber() || !node.path("y").isNumber()
                || !node.path("width").isNumber() || !node.path("height").isNumber()) {
            return null;
        }
        return ExtractedField.Box.of(node.path("x").asInt(), node.path("y").asInt(), node.path("width").asInt(),
                node.path("height").asInt());
    }

    private static Extraction extraction(String text, String model, DocumentType type, long input, long output) {
        JsonNode root;
        try {
            root = JSON.readTree(text);
        } catch (JacksonException failure) {
            throw new DocumentUnderstandingException("Réponse du modèle illisible (JSON attendu)", failure);
        }
        if (root == null || !root.isObject()) {
            throw new DocumentUnderstandingException("Réponse du modèle illisible (objet JSON attendu)");
        }
        String schemaVersion = ExtractionSchemas.version(type);
        if (!root.path("readable").asBoolean(false)) {
            return Extraction.unreadable(model, ExtractionPrompt.VERSION, schemaVersion, input, output);
        }
        DocumentType detected = null;
        for (DocumentType candidate : DocumentType.values()) {
            if (candidate.name().equals(root.path("detectedType").asString(""))) {
                detected = candidate;
            }
        }
        Map<String, ExtractedField> fields = new LinkedHashMap<>();
        JsonNode nodes = root.path("fields");
        for (String name : nodes.propertyNames()) {
            JsonNode field = nodes.get(name);
            JsonNode value = field.get("value");
            String read = value == null || value.isNull() || value.asString().isBlank() ? null : value.asString();
            fields.put(name, new ExtractedField(read, Math.clamp(field.path("confidence").asDouble(0), 0, 1),
                    box(field.path("box"))));
        }
        List<String> mrz = new ArrayList<>();
        root.path("mrz").forEach(line -> mrz.add(line.asString()));
        return new Extraction(true, detected, fields, mrz, model, ExtractionPrompt.VERSION, schemaVersion, input,
                output);
    }
}
