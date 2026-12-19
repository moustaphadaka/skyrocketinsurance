package com.skyrocket.core.product.studio.pricing;

import com.skyrocket.core.product.studio.definition.HitPolicy;
import com.skyrocket.kernel.error.LocalizedMessage;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/** Table de décision prête à l'emploi : conditions analysées, résultats en {@code double}. */
public final class CompiledTable {

    private final String code;
    private final String pointer;
    private final HitPolicy policy;
    private final List<String> inputs;
    private final List<List<CellCondition>> rows;
    private final double[] results;
    private final Double defaultResult;

    CompiledTable(
            String code,
            String pointer,
            HitPolicy policy,
            List<String> inputs,
            List<List<CellCondition>> rows,
            double[] results,
            Double defaultResult) {
        this.code = code;
        this.pointer = pointer;
        this.policy = policy;
        this.inputs = List.copyOf(inputs);
        this.rows = List.copyOf(rows);
        this.results = results.clone();
        this.defaultResult = defaultResult;
    }

    /** Résultat d'une recherche et lignes retenues (indices à partir de 0 ; vide si le défaut s'applique). */
    public record Lookup(double result, List<Integer> rows) {
        public Lookup {
            rows = List.copyOf(rows);
        }
    }

    public String code() {
        return code;
    }

    public String pointer() {
        return pointer;
    }

    public int rowCount() {
        return rows.size();
    }

    /**
     * Applique la politique de résultat aux valeurs des entrées.
     *
     * @throws PricingFailure si plusieurs lignes s'appliquent à une table {@code UNIQUE}, ou si aucune ne
     *     s'applique et que la table n'a pas de défaut
     */
    public Lookup lookup(Map<String, Object> values) {
        List<Integer> matching = new ArrayList<>();
        for (int row = 0; row < rows.size(); row++) {
            if (matches(rows.get(row), values)) {
                matching.add(row);
                if (policy == HitPolicy.FIRST) {
                    break;
                }
            }
        }
        if (matching.isEmpty()) {
            if (defaultResult != null) {
                return new Lookup(defaultResult, List.of());
            }
            String given = inputs.stream()
                    .map(input -> input + " = " + display(values.get(input)))
                    .collect(Collectors.joining(", "));
            throw new PricingFailure(pointer, LocalizedMessage.of(
                    "Table " + code + " : aucune ligne ne s'applique à " + given
                            + ", et la table n'a pas de valeur par défaut.",
                    "Table " + code + ": no row applies to " + given + ", and the table has no default value."));
        }
        if (policy == HitPolicy.UNIQUE && matching.size() > 1) {
            throw new PricingFailure(pointer, LocalizedMessage.of(
                    "Table " + code + " : plusieurs lignes s'appliquent (lignes " + lines(matching, " et ")
                            + ") alors que la politique UNIQUE n'en admet qu'une.",
                    "Table " + code + ": several rows apply (rows " + lines(matching, " and ")
                            + ") but the UNIQUE policy allows only one."));
        }
        double result = 0;
        for (int row : matching) {
            result += results[row];
        }
        return new Lookup(result, matching);
    }

    private boolean matches(List<CellCondition> cells, Map<String, Object> values) {
        for (int column = 0; column < cells.size(); column++) {
            Object value = values.get(inputs.get(column));
            if (value == null) {
                throw new PricingFailure(pointer, LocalizedMessage.of(
                        "Table " + code + " : l'entrée " + inputs.get(column) + " n'est pas fournie.",
                        "Table " + code + ": input " + inputs.get(column) + " is not provided."));
            }
            if (!cells.get(column).matches(value)) {
                return false;
            }
        }
        return true;
    }

    /** Numéros de ligne lisibles (à partir de 1) : « 1 et 3 », « 1, 2 et 4 ». */
    private static String lines(List<Integer> rows, String and) {
        List<String> numbers = rows.stream().map(row -> String.valueOf(row + 1)).toList();
        if (numbers.size() == 1) {
            return numbers.getFirst();
        }
        return String.join(", ", numbers.subList(0, numbers.size() - 1)) + and + numbers.getLast();
    }

    static String display(Object value) {
        if (value instanceof Number number) {
            return BigDecimal.valueOf(number.doubleValue()).stripTrailingZeros().toPlainString();
        }
        return String.valueOf(value);
    }
}
