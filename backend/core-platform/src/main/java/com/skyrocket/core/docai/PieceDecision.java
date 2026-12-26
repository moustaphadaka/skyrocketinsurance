package com.skyrocket.core.docai;

import com.skyrocket.core.docai.checks.CheckResult;
import com.skyrocket.core.docai.checks.ExtractedField;
import com.skyrocket.kernel.error.LocalizedMessage;
import java.util.List;
import java.util.Map;

/**
 * Décision sur une pièce, gardée avec elle : contrôles et leurs résultats, consigne (nulle pour une pièce validée),
 * champs lus, modèle effectivement utilisé, versions du prompt et du schéma, durée de la lecture, jetons consommés,
 * motif d'une décision humaine (nul pour une décision automatique), type détecté et lignes MRZ lues (pour rejouer les
 * contrôles) et corrections d'un agent (§7.7).
 */
public record PieceDecision(
        List<CheckResult> checks,
        LocalizedMessage instruction,
        Map<String, ExtractedField> fields,
        String model,
        String promptVersion,
        String schemaVersion,
        long latencyMs,
        long inputTokens,
        long outputTokens,
        String reason,
        DocumentType detectedType,
        List<String> mrz,
        List<Correction> corrections) {

    /** Champ corrigé par un agent : valeur lue par le modèle et valeur retenue. */
    public record Correction(String field, String before, String after) {}

    public PieceDecision {
        checks = checks == null ? List.of() : List.copyOf(checks);
        fields = fields == null ? Map.of() : Map.copyOf(fields);
        mrz = mrz == null ? List.of() : List.copyOf(mrz);
        corrections = corrections == null ? List.of() : List.copyOf(corrections);
    }

    public PieceDecision(List<CheckResult> checks, LocalizedMessage instruction, Map<String, ExtractedField> fields,
            String model, String promptVersion, String schemaVersion, long latencyMs, long inputTokens,
            long outputTokens, String reason) {
        this(checks, instruction, fields, model, promptVersion, schemaVersion, latencyMs, inputTokens, outputTokens,
                reason, null, List.of(), List.of());
    }
}
