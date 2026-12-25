package com.skyrocket.core.docai;

import com.skyrocket.core.docai.checks.CheckResult;
import com.skyrocket.core.docai.checks.ExtractedField;
import com.skyrocket.kernel.error.LocalizedMessage;
import java.util.List;
import java.util.Map;

/**
 * Décision sur une pièce, gardée avec elle : contrôles et leurs résultats, consigne (nulle pour une pièce validée),
 * champs lus, modèle effectivement utilisé, versions du prompt et du schéma, durée de la lecture, jetons consommés et
 * motif d'une décision humaine (nul pour une décision automatique).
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
        String reason) {

    public PieceDecision {
        checks = checks == null ? List.of() : List.copyOf(checks);
        fields = fields == null ? Map.of() : Map.copyOf(fields);
    }
}
