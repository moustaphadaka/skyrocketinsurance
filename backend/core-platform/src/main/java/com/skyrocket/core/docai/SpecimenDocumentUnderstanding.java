package com.skyrocket.core.docai;

import com.skyrocket.core.docai.checks.ExtractedField;
import com.skyrocket.core.docai.checks.Extraction;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Lecteur des spécimens de développement et de test ({@code skyrocket.docai.provider=specimen}, jamais en production) :
 * les champs « lus » sont ceux du bloc PNG {@code tEXt} de mot-clé {@code skyrocket-specimen} du fichier d'origine
 * (JSON {@code {"type", "fields": {nom: {"value", "confidence"}}, "mrz": [...]}}). Sans bloc, la pièce est illisible.
 */
class SpecimenDocumentUnderstanding implements DocumentUnderstandingPort {

    static final String KEYWORD = "skyrocket-specimen";
    static final String MODEL = "specimen";
    static final String VERSION = "specimen-1";
    private static final byte[] PNG_SIGNATURE = {(byte) 0x89, 'P', 'N', 'G', '\r', '\n', 0x1A, '\n'};
    private static final JsonMapper JSON = JsonMapper.builder().build();

    @Override
    public Extraction read(UnderstandingRequest request) {
        String text = specimenText(request.original());
        if (text == null) {
            return Extraction.unreadable(MODEL, VERSION, VERSION, 0, 0);
        }
        JsonNode root;
        try {
            root = JSON.readTree(text);
        } catch (JacksonException e) {
            return Extraction.unreadable(MODEL, VERSION, VERSION, 0, 0);
        }
        if (!root.path("readable").asBoolean(true)) {
            return Extraction.unreadable(MODEL, VERSION, VERSION, 0, 0);
        }
        DocumentType type = null;
        for (DocumentType candidate : DocumentType.values()) {
            if (candidate.name().equals(root.path("type").asString(""))) {
                type = candidate;
            }
        }
        Map<String, ExtractedField> fields = new LinkedHashMap<>();
        JsonNode fieldNodes = root.path("fields");
        for (String name : fieldNodes.propertyNames()) {
            JsonNode field = fieldNodes.get(name);
            JsonNode value = field.get("value");
            JsonNode box = field.path("box");
            fields.put(name, new ExtractedField(value == null || value.isNull() ? null : value.asString(),
                    field.path("confidence").asDouble(0), box.isArray() && box.size() == 4
                            ? ExtractedField.Box.of(box.get(0).asInt(), box.get(1).asInt(), box.get(2).asInt(),
                                    box.get(3).asInt())
                            : null));
        }
        List<String> mrz = new ArrayList<>();
        root.path("mrz").forEach(line -> mrz.add(line.asString()));
        return new Extraction(true, type, fields, mrz, MODEL, VERSION, VERSION, 0, 0);
    }

    /** Texte du bloc {@code tEXt} du spécimen, ou nul (pas un PNG, pas de bloc). */
    static String specimenText(byte[] png) {
        if (png == null || png.length < PNG_SIGNATURE.length
                || !Arrays.equals(Arrays.copyOf(png, PNG_SIGNATURE.length), PNG_SIGNATURE)) {
            return null;
        }
        ByteBuffer buffer = ByteBuffer.wrap(png);
        buffer.position(PNG_SIGNATURE.length);
        while (buffer.remaining() >= 12) {
            int length = buffer.getInt();
            byte[] type = new byte[4];
            buffer.get(type);
            if (length < 0 || length > buffer.remaining() - 4) {
                return null;
            }
            byte[] data = new byte[length];
            buffer.get(data);
            buffer.getInt();
            String chunk = new String(type, StandardCharsets.ISO_8859_1);
            if ("tEXt".equals(chunk)) {
                String content = new String(data, StandardCharsets.ISO_8859_1);
                int separator = content.indexOf('\0');
                if (separator > 0 && KEYWORD.equals(content.substring(0, separator))) {
                    return content.substring(separator + 1);
                }
            }
            if ("IEND".equals(chunk)) {
                return null;
            }
        }
        return null;
    }
}
