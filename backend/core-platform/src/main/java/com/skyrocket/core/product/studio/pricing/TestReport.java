package com.skyrocket.core.product.studio.pricing;

import com.skyrocket.core.product.studio.checks.Finding;
import com.skyrocket.kernel.error.LocalizedMessage;
import java.util.ArrayList;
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
        return findings().isEmpty();
    }

    /**
     * Constats du contrôle {@code TESTS} (§4.5 n°10) : un seul « corrigez d'abord le modèle » quand rien n'a pu
     * être joué ; sinon l'absence de test, les écarts de chaque test, puis les éléments non couverts.
     */
    public List<Finding> findings() {
        if (!runnable) {
            return List.of(new Finding("/pricing", LocalizedMessage.of(
                    "Les jeux de tests ne peuvent pas être joués : corrigez d'abord le modèle tarifaire"
                            + " (contrôle PRICING).",
                    "The test cases cannot run: fix the pricing model first (PRICING check).")));
        }
        List<Finding> findings = new ArrayList<>();
        if (outcomes.isEmpty()) {
            findings.add(new Finding("/pricing/tests", LocalizedMessage.of(
                    "Le modèle tarifaire doit avoir au moins un jeu de test.",
                    "The pricing model needs at least one test case.")));
        }
        outcomes.forEach(outcome -> findings.addAll(outcome.findings()));
        findings.addAll(uncovered);
        return findings;
    }
}
