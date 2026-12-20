package com.skyrocket.core.product.studio.pricing;

import dev.cel.runtime.CelRuntime;
import java.util.List;

/** Étape compilée d'un composant tarifaire ; {@code pointer} désigne l'étape dans la définition. */
public sealed interface CompiledStep {

    int index();

    String pointer();

    record Table(int index, String pointer, CompiledTable table, String into) implements CompiledStep {}

    record Formula(int index, String pointer, String into, CelRuntime.Program program) implements CompiledStep {}

    record Coefficients(int index, String pointer, List<CompiledFactor> factors) implements CompiledStep {
        public Coefficients {
            factors = List.copyOf(factors);
        }
    }

    record Floor(int index, String pointer, double minimum) implements CompiledStep {}

    /** Remise ou majoration : la prime est multipliée par 1 + valeur de {@code variable} / 100. */
    record Adjustment(int index, String pointer, String variable) implements CompiledStep {}

    /** Durée : coefficient lu dans {@code table} pour la durée en mois, ou prorata (durée / 12) sans table. */
    record Duration(int index, String pointer, CompiledTable table) implements CompiledStep {}

    /** Plancher lu dans la table de tarif minimum RC du pack juridictionnel, compilée pour le produit. */
    record PackFloor(int index, String pointer, CompiledTable table) implements CompiledStep {}

    /** Facteur compilé ; {@code pointer} désigne le facteur dans la définition. */
    record CompiledFactor(String code, String pointer, CelRuntime.Program condition, double factor) {}
}
