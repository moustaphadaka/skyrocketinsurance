package com.skyrocket.core.product.studio.pricing;

import com.skyrocket.core.product.studio.checks.Finding;
import java.util.List;

/**
 * Rapport des jeux de tests : un résultat par test, dans l'ordre du modèle, et éléments du modèle
 * qu'aucun test n'atteint (lignes de table, facteurs). {@code runnable} est faux quand le modèle ne compile
 * pas : aucun test n'est joué.
 */
public record TestReport(boolean runnable, List<TestOutcome> outcomes, List<Finding> uncovered) {

    public TestReport {
        outcomes = List.copyOf(outcomes);
        uncovered = List.copyOf(uncovered);
    }

    static TestReport notRunnable() {
        return new TestReport(false, List.of(), List.of());
    }

    /** Au moins un test, tous au vert, couverture complète. */
    public boolean passed() {
        return runnable
                && !outcomes.isEmpty()
                && outcomes.stream().allMatch(TestOutcome::passed)
                && uncovered.isEmpty();
    }
}
