package com.skyrocket.core.product.studio.pricing;

import com.skyrocket.core.product.studio.checks.Finding;
import com.skyrocket.kernel.error.LocalizedMessage;
import java.util.ArrayList;
import java.util.List;

/**
 * Rapport des jeux de tests : un résultat par test, dans l'ordre du modèle, éléments du modèle qu'aucun test
 * n'atteint (lignes de table, facteurs) et un résultat par test de propriété. {@code runnable} est faux quand le modèle ne compile
 * pas : aucun test n'est joué.
 */
public record TestReport(
        boolean runnable, List<TestOutcome> outcomes, List<Finding> uncovered, List<PropertyOutcome> properties) {

    public TestReport {
        outcomes = List.copyOf(outcomes);
        uncovered = List.copyOf(uncovered);
        properties = List.copyOf(properties);
    }

    public static TestReport notRunnable() {
        return new TestReport(false, List.of(), List.of(), List.of());
    }

    /** Au moins un test, tous au vert, couverture complète. */
    public boolean passed() {
        return findings().isEmpty();
    }

    /**
     * Constats qui ne tiennent à aucun test ni à aucun élément du modèle : « corrigez d'abord le modèle » quand
     * rien n'a pu être joué, l'absence de jeu de test sinon.
     */
    public List<Finding> general() {
        if (!runnable) {
            return List.of(new Finding("/pricing", LocalizedMessage.of(
                    "Les jeux de tests ne peuvent pas être joués : corrigez d'abord le modèle tarifaire"
                            + " (contrôle PRICING).",
                    "The test cases cannot run: fix the pricing model first (PRICING check).")));
        }
        return outcomes.isEmpty()
                ? List.of(new Finding("/pricing/tests", LocalizedMessage.of(
                        "Le modèle tarifaire doit avoir au moins un jeu de test.",
                        "The pricing model needs at least one test case.")))
                : List.of();
    }

    /**
     * Constats du contrôle {@code TESTS} (§4.5 n°10) : généraux, puis écarts de chaque test, puis non-couverture,
     * puis propriétés non respectées.
     */
    public List<Finding> findings() {
        List<Finding> findings = new ArrayList<>(general());
        outcomes.forEach(outcome -> findings.addAll(outcome.findings()));
        findings.addAll(uncovered);
        properties.forEach(property -> findings.addAll(property.findings()));
        return findings;
    }
}
