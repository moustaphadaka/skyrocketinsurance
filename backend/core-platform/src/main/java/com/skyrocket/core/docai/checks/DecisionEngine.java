package com.skyrocket.core.docai.checks;

import com.skyrocket.core.docai.PieceStatus;
import com.skyrocket.core.docai.policy.DocumentRule;
import com.skyrocket.core.docai.policy.Severity;
import java.util.List;

/**
 * Décision par la politique (§7.6) : un échec bloquant refuse la pièce avec la consigne du premier échec bloquant ;
 * sinon un échec à revoir ou une incertitude la met à vérifier avec le premier motif ; sinon elle est validée.
 */
public final class DecisionEngine {

    private DecisionEngine() {
    }

    public static Decision decide(DocumentRule rule, List<CheckResult> results) {
        CheckResult review = null;
        for (CheckResult result : results) {
            Severity severity = rule.checks().getOrDefault(result.code(), result.code().defaultSeverity());
            if (result.outcome() == CheckResult.Outcome.FAILED && severity == Severity.BLOCKING) {
                return new Decision(PieceStatus.REJECTED, result.message());
            }
            if (review == null && result.outcome() != CheckResult.Outcome.PASSED) {
                review = result;
            }
        }
        return review == null ? new Decision(PieceStatus.VALIDATED, null)
                : new Decision(PieceStatus.TO_REVIEW, review.message());
    }
}
