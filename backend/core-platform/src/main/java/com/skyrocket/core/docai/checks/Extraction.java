package com.skyrocket.core.docai.checks;

import com.skyrocket.core.docai.DocumentType;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Lecture d'une pièce par le modèle : lisible ou non, type reconnu (nul si autre document), champs lus, bande de
 * lecture automatique (lignes brutes), versions du modèle effectivement utilisé, du prompt et du schéma, jetons
 * consommés, et lecture refusée par le modèle (la pièce va alors à un agent). Le modèle lit ; il ne décide pas.
 */
public record Extraction(
        boolean readable,
        DocumentType detectedType,
        Map<String, ExtractedField> fields,
        List<String> mrz,
        String model,
        String promptVersion,
        String schemaVersion,
        long inputTokens,
        long outputTokens,
        boolean refused) {

    public Extraction {
        fields = fields == null ? Map.of() : Collections.unmodifiableMap(new LinkedHashMap<>(fields));
        mrz = mrz == null ? List.of() : List.copyOf(mrz);
    }

    /** Lecture acceptée par le modèle. */
    public Extraction(boolean readable, DocumentType detectedType, Map<String, ExtractedField> fields, List<String> mrz,
            String model, String promptVersion, String schemaVersion, long inputTokens, long outputTokens) {
        this(readable, detectedType, fields, mrz, model, promptVersion, schemaVersion, inputTokens, outputTokens,
                false);
    }

    /** Pièce que le modèle dit illisible. */
    public static Extraction unreadable(String model, String promptVersion, String schemaVersion, long inputTokens,
            long outputTokens) {
        return new Extraction(false, null, Map.of(), List.of(), model, promptVersion, schemaVersion, inputTokens,
                outputTokens);
    }

    /** Lecture refusée par le modèle (et par son repli) : rien n'est lu, un agent décidera. */
    public static Extraction refused(String model, String promptVersion, String schemaVersion, long inputTokens,
            long outputTokens) {
        return new Extraction(false, null, Map.of(), List.of(), model, promptVersion, schemaVersion, inputTokens,
                outputTokens, true);
    }

    /** Même lecture, sans les zones qui débordent d'une image de {@code width} × {@code height}. */
    public Extraction withinImage(int width, int height) {
        Map<String, ExtractedField> bounded = new LinkedHashMap<>();
        fields.forEach((name, field) -> bounded.put(name, field.box() == null || field.box().within(width, height)
                ? field : new ExtractedField(field.value(), field.confidence())));
        return new Extraction(readable, detectedType, bounded, mrz, model, promptVersion, schemaVersion, inputTokens,
                outputTokens, refused);
    }

    /** Champ lu, ou champ vide de confiance nulle. */
    public ExtractedField field(String name) {
        return fields.getOrDefault(name, new ExtractedField(null, 0));
    }
}
