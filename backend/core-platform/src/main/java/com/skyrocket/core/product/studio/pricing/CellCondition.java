package com.skyrocket.core.product.studio.pricing;

import com.skyrocket.core.product.studio.definition.VariableType;
import com.skyrocket.kernel.error.LocalizedMessage;
import java.util.Arrays;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Condition d'une cellule de table de décision, en syntaxe de tests unaires DMN réduite : {@code -} (toute
 * valeur), une valeur ({@code ESSENCE}, {@code 7}, {@code true}), une liste ({@code ESSENCE, DIESEL}), une
 * comparaison ({@code < 5}, {@code <= 5}, {@code > 5}, {@code >= 5}) ou un intervalle ({@code [1..5[} :
 * 1 inclus, 5 exclu ; {@code ]} tourné vers l'extérieur exclut la borne). Les textes s'écrivent sans
 * guillemets.
 */
public sealed interface CellCondition {

    Pattern NUMBER = Pattern.compile("-?[0-9]+(\\.[0-9]+)?");
    Pattern COMPARISON = Pattern.compile("(<=|>=|<|>)\\s*(.+)");
    Pattern INTERVAL = Pattern.compile("([\\[\\]])\\s*(-?[0-9]+(?:\\.[0-9]+)?)\\s*\\.\\.\\s*(-?[0-9]+(?:\\.[0-9]+)?)\\s*([\\[\\]])");

    /** Vraie si la valeur (Double, String ou Boolean selon le type de la variable) satisfait la cellule. */
    boolean matches(Object value);

    /** Valeurs citées par la cellule (égalité ou liste), pour les comparer à la liste de la variable. */
    default List<Object> literals() {
        return List.of();
    }

    static CellCondition parse(String cell, VariableType type) {
        String text = cell == null ? "" : cell.strip();
        if (text.isEmpty()) {
            throw new SyntaxError(LocalizedMessage.of(
                    "Cellule vide : écrivez « - » pour accepter toute valeur.",
                    "Empty cell: write \"-\" to accept any value."));
        }
        if (text.equals("-")) {
            return new Any();
        }
        if (text.startsWith("[") || text.startsWith("]")) {
            requireNumber(type);
            return interval(text);
        }
        Matcher comparison = COMPARISON.matcher(text);
        if (comparison.matches()) {
            requireNumber(type);
            return new Comparison(comparison.group(1), number(comparison.group(2).strip()));
        }
        if (text.contains(",")) {
            List<Object> values = Arrays.stream(text.split(","))
                    .map(String::strip)
                    .map(value -> literal(value, type))
                    .toList();
            return new In(values);
        }
        return new In(List.of(literal(text, type)));
    }

    private static void requireNumber(VariableType type) {
        if (type != VariableType.NUMBER) {
            throw new SyntaxError(LocalizedMessage.of(
                    "Comparaison ou intervalle réservé aux variables numériques ; écrivez une valeur ou une liste.",
                    "Comparisons and intervals are for numeric variables only; write a value or a list."));
        }
    }

    private static CellCondition interval(String text) {
        Matcher matcher = INTERVAL.matcher(text);
        if (!matcher.matches()) {
            throw new SyntaxError(LocalizedMessage.of(
                    "Intervalle illisible : écrivez par exemple [1..5[ (1 inclus, 5 exclu) ou [1..5] (bornes"
                            + " incluses).",
                    "Unreadable interval: write for example [1..5[ (1 included, 5 excluded) or [1..5] (bounds"
                            + " included)."));
        }
        double low = Double.parseDouble(matcher.group(2));
        double high = Double.parseDouble(matcher.group(3));
        boolean lowIncluded = matcher.group(1).equals("[");
        boolean highIncluded = matcher.group(4).equals("]");
        if (low > high || (low == high && !(lowIncluded && highIncluded))) {
            throw new SyntaxError(LocalizedMessage.of(
                    "Intervalle vide ou inversé : la borne basse doit être inférieure à la borne haute.",
                    "Empty or reversed interval: the lower bound must be below the upper bound."));
        }
        return new Interval(low, lowIncluded, high, highIncluded);
    }

    private static Object literal(String text, VariableType type) {
        if (text.isEmpty()) {
            throw new SyntaxError(LocalizedMessage.of(
                    "Valeur vide dans la liste.", "Empty value in the list."));
        }
        return switch (type) {
            case NUMBER -> number(text);
            case BOOLEAN -> {
                if (!text.equals("true") && !text.equals("false")) {
                    throw new SyntaxError(LocalizedMessage.of(
                            "true ou false attendu.", "true or false expected."));
                }
                yield Boolean.valueOf(text);
            }
            case TEXT -> text;
        };
    }

    private static double number(String text) {
        if (!NUMBER.matcher(text).matches()) {
            throw new SyntaxError(LocalizedMessage.of(
                    "Nombre attendu, avec un point décimal, par exemple 7 ou 2.5 : « " + text + " ».",
                    "Number expected, with a decimal point, for example 7 or 2.5: \"" + text + "\"."));
        }
        return Double.parseDouble(text);
    }

    private static double numeric(Object value) {
        return ((Number) value).doubleValue();
    }

    /** {@code -} : toute valeur. */
    record Any() implements CellCondition {
        @Override
        public boolean matches(Object value) {
            return true;
        }
    }

    /** Une valeur ou une liste de valeurs. */
    record In(List<Object> values) implements CellCondition {
        @Override
        public boolean matches(Object value) {
            for (Object candidate : values) {
                if (candidate instanceof Double number
                        ? value instanceof Number given && given.doubleValue() == number
                        : candidate.equals(value)) {
                    return true;
                }
            }
            return false;
        }

        @Override
        public List<Object> literals() {
            return values;
        }
    }

    record Comparison(String operator, double bound) implements CellCondition {
        @Override
        public boolean matches(Object value) {
            if (!(value instanceof Number)) {
                return false;
            }
            double number = numeric(value);
            return switch (operator) {
                case "<" -> number < bound;
                case "<=" -> number <= bound;
                case ">" -> number > bound;
                default -> number >= bound;
            };
        }
    }

    record Interval(double low, boolean lowIncluded, double high, boolean highIncluded) implements CellCondition {
        @Override
        public boolean matches(Object value) {
            if (!(value instanceof Number)) {
                return false;
            }
            double number = numeric(value);
            return (lowIncluded ? number >= low : number > low) && (highIncluded ? number <= high : number < high);
        }
    }

    /** Cellule illisible ; le message dit comment l'écrire. */
    final class SyntaxError extends IllegalArgumentException {

        private final transient LocalizedMessage message;

        public SyntaxError(LocalizedMessage message) {
            super(message.in("fr"));
            this.message = message;
        }

        public LocalizedMessage message() {
            return message;
        }
    }
}
