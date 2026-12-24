package com.skyrocket.core.product.studio.checks;

import com.skyrocket.core.product.studio.definition.PricingVariable;
import com.skyrocket.core.product.studio.definition.ProductDefinition;
import com.skyrocket.core.product.studio.definition.Question;
import com.skyrocket.core.product.studio.definition.QuestionCondition;
import com.skyrocket.core.product.studio.definition.QuestionOption;
import com.skyrocket.core.product.studio.definition.QuestionType;
import com.skyrocket.core.product.studio.definition.Questionnaire;
import com.skyrocket.core.product.studio.definition.QuestionnaireStep;
import com.skyrocket.core.product.studio.definition.VariableType;
import com.skyrocket.kernel.error.LocalizedMessage;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import tools.jackson.databind.JsonNode;

/**
 * Contrôle n°8 (§4.5) : le questionnaire couvre chaque variable tarifaire, chaque question liée a le type et les
 * valeurs de sa variable, est obligatoire et toujours posée, et chaque condition d'affichage porte sur une question
 * posée avant, par des valeurs ou des bornes selon son type. Sans questionnaire, la vente demande chaque variable
 * directement : le contrôle passe.
 */
public final class QuestionnaireChecks {

    private static final String QUESTIONS = "/questionnaire/questions/";

    private QuestionnaireChecks() {}

    public static List<Finding> check(ProductDefinition definition) {
        Questionnaire questionnaire = definition.questionnaire();
        if (questionnaire == null) {
            return List.of();
        }
        List<PricingVariable> variables =
                definition.pricing() == null ? List.of() : definition.pricing().variables();
        List<Finding> findings = new ArrayList<>();
        Set<String> steps = steps(questionnaire, findings);
        List<Question> order = questionnaire.displayOrder();
        Map<String, Question> byCode = new HashMap<>();
        Map<String, String> boundBy = new HashMap<>();
        List<Question> questions = questionnaire.questions();
        for (int i = 0; i < questions.size(); i++) {
            Question question = questions.get(i);
            String pointer = QUESTIONS + i;
            if (byCode.putIfAbsent(question.code(), question) != null) {
                findings.add(finding(pointer + "/code",
                        "Code de question en double : " + question.code() + ".",
                        "Duplicate question code: " + question.code() + "."));
            }
            if (!steps.contains(question.step())) {
                findings.add(finding(pointer + "/step",
                        "Étape inconnue : " + question.step() + ".", "Unknown step: " + question.step() + "."));
            }
            options(question, pointer, findings);
            bounds(question, pointer, findings);
            if (question.maxLength() != null && question.type() != QuestionType.TEXT) {
                findings.add(finding(pointer + "/maxLength",
                        "Seule une question TEXT a une longueur maximale.",
                        "Only a TEXT question has a maximum length."));
            }
            if (question.variable() != null) {
                binding(question, pointer, variables, boundBy, findings);
            }
            for (int k = 0; k < question.showIf().size(); k++) {
                condition(question, question.showIf().get(k), pointer + "/showIf/" + k, order, byCode, findings);
            }
        }
        for (int i = 0; i < variables.size(); i++) {
            PricingVariable variable = variables.get(i);
            if (!boundBy.containsKey(variable.code())) {
                findings.add(finding("/pricing/variables/" + i,
                        "La variable tarifaire " + variable.code() + " n'est demandée par aucune question.",
                        "Pricing variable " + variable.code() + " is asked by no question."));
            }
        }
        return findings;
    }

    /** Codes d'étape uniques, chaque étape avec au moins une question ; rend les codes connus. */
    private static Set<String> steps(Questionnaire questionnaire, List<Finding> findings) {
        Set<String> codes = new HashSet<>();
        for (int i = 0; i < questionnaire.steps().size(); i++) {
            QuestionnaireStep step = questionnaire.steps().get(i);
            String pointer = "/questionnaire/steps/" + i;
            if (!codes.add(step.code())) {
                findings.add(finding(pointer + "/code",
                        "Code d'étape en double : " + step.code() + ".", "Duplicate step code: " + step.code() + "."));
            } else if (questionnaire.questions().stream().noneMatch(q -> step.code().equals(q.step()))) {
                findings.add(finding(pointer,
                        "L'étape " + step.code() + " n'a aucune question.", "Step " + step.code() + " has no question."));
            }
        }
        return codes;
    }

    private static void options(Question question, String pointer, List<Finding> findings) {
        if (question.type() != QuestionType.LIST) {
            if (!question.options().isEmpty()) {
                findings.add(finding(pointer + "/options",
                        "Seule une question LIST a des options.", "Only a LIST question has options."));
            }
            return;
        }
        if (question.options().isEmpty()) {
            findings.add(finding(pointer + "/options",
                    "Une question LIST demande au moins une option.", "A LIST question needs at least one option."));
            return;
        }
        Set<String> values = new HashSet<>();
        for (QuestionOption option : question.options()) {
            if (!values.add(option.value())) {
                findings.add(finding(pointer + "/options",
                        "Option en double : " + option.value() + ".", "Duplicate option: " + option.value() + "."));
            }
        }
    }

    private static void bounds(Question question, String pointer, List<Finding> findings) {
        if (question.minimum() == null && question.maximum() == null) {
            return;
        }
        String at = pointer + (question.minimum() != null ? "/minimum" : "/maximum");
        if (!question.type().numeric()) {
            findings.add(finding(at, "Seul un nombre ou un montant se borne.", "Only a number or an amount has bounds."));
        } else if (question.variable() != null) {
            findings.add(finding(at,
                    "Une question liée reprend les bornes de sa variable " + question.variable() + " : retirez les"
                            + " siennes.",
                    "A linked question takes the bounds of its variable " + question.variable() + ": remove its own."));
        } else if (question.minimum() != null && question.maximum() != null
                && question.minimum().compareTo(question.maximum()) > 0) {
            findings.add(finding(at, "Le minimum dépasse le maximum.", "The minimum exceeds the maximum."));
        }
    }

    /** Variable connue, liée une seule fois, de type compatible ; question liée obligatoire et sans condition. */
    private static void binding(
            Question question,
            String pointer,
            List<PricingVariable> variables,
            Map<String, String> boundBy,
            List<Finding> findings) {
        PricingVariable variable = variables.stream()
                .filter(candidate -> candidate.code().equals(question.variable()))
                .findFirst()
                .orElse(null);
        if (variable == null) {
            findings.add(finding(pointer + "/variable",
                    "Variable tarifaire inconnue : " + question.variable() + ".",
                    "Unknown pricing variable: " + question.variable() + "."));
            return;
        }
        String first = boundBy.putIfAbsent(variable.code(), question.code());
        if (first != null) {
            findings.add(finding(pointer + "/variable",
                    "La variable " + variable.code() + " est déjà demandée par la question " + first + ".",
                    "Variable " + variable.code() + " is already asked by question " + first + "."));
        } else {
            compatibility(question, pointer, variable, findings);
        }
        if (!question.required()) {
            findings.add(finding(pointer + "/required",
                    "Une question liée à une variable tarifaire est obligatoire.",
                    "A question linked to a pricing variable is required."));
        }
        if (!question.showIf().isEmpty()) {
            findings.add(finding(pointer + "/showIf",
                    "Une question liée à une variable tarifaire est toujours posée : retirez sa condition.",
                    "A question linked to a pricing variable is always asked: remove its condition."));
        }
    }

    private static void compatibility(
            Question question, String pointer, PricingVariable variable, List<Finding> findings) {
        QuestionType type = question.type();
        boolean list = variable.type() == VariableType.TEXT && !variable.values().isEmpty();
        boolean compatible = switch (variable.type()) {
            case NUMBER -> type.numeric();
            case BOOLEAN -> type == QuestionType.BOOLEAN;
            case TEXT -> type == (list ? QuestionType.LIST : QuestionType.TEXT);
        };
        if (!compatible) {
            String expected = switch (variable.type()) {
                case NUMBER -> "NUMBER ou AMOUNT";
                case BOOLEAN -> "BOOLEAN";
                case TEXT -> list ? "LIST" : "TEXT";
            };
            findings.add(finding(pointer + "/variable",
                    "La question " + question.code() + " (" + type + ") ne peut pas demander la variable "
                            + variable.code() + " : type attendu " + expected + ".",
                    "Question " + question.code() + " (" + type + ") cannot ask variable " + variable.code()
                            + ": expected type " + expected.replace(" ou ", " or ") + "."));
            return;
        }
        if (list) {
            Set<String> options = question.options().stream().map(QuestionOption::value)
                    .collect(Collectors.toCollection(LinkedHashSet::new));
            Set<String> missing = new LinkedHashSet<>(variable.values());
            missing.removeAll(options);
            Set<String> extra = new LinkedHashSet<>(options);
            variable.values().forEach(extra::remove);
            if (!missing.isEmpty() || !extra.isEmpty()) {
                String detail = (missing.isEmpty() ? "" : " manquantes : " + String.join(", ", missing) + " ;")
                        + (extra.isEmpty() ? "" : " en trop : " + String.join(", ", extra) + " ;");
                String detailEn = (missing.isEmpty() ? "" : " missing: " + String.join(", ", missing) + ";")
                        + (extra.isEmpty() ? "" : " extra: " + String.join(", ", extra) + ";");
                findings.add(finding(pointer + "/variable",
                        "Les options de la question " + question.code() + " reprennent exactement les valeurs de la"
                                + " variable " + variable.code() + " —" + detail.substring(0, detail.length() - 2) + ".",
                        "The options of question " + question.code() + " match the values of variable "
                                + variable.code() + " exactly —" + detailEn.substring(0, detailEn.length() - 1) + "."));
            }
        }
    }

    /** Condition sur une question posée avant ; valeurs (oui ou non, option, texte) ou bornes selon son type. */
    private static void condition(
            Question question,
            QuestionCondition condition,
            String pointer,
            List<Question> order,
            Map<String, Question> byCode,
            List<Finding> findings) {
        Question target = byCode.get(condition.question());
        if (target == null) {
            findings.add(finding(pointer + "/question",
                    "Question inconnue : " + condition.question() + ".",
                    "Unknown question: " + condition.question() + "."));
            return;
        }
        if (order.indexOf(target) >= order.indexOf(question)) {
            findings.add(finding(pointer + "/question",
                    "La condition porte sur une question posée avant celle-ci, pas sur " + condition.question() + ".",
                    "The condition must refer to a question asked before this one, not " + condition.question() + "."));
            return;
        }
        boolean values = condition.values() != null && !condition.values().isEmpty();
        boolean bounds = condition.minimum() != null || condition.maximum() != null;
        if (values == bounds) {
            findings.add(finding(pointer,
                    "Une condition porte soit sur des valeurs, soit sur des bornes.",
                    "A condition has either values or bounds."));
        } else if (bounds && !target.type().numeric()) {
            findings.add(finding(pointer,
                    "Seule une question numérique se compare à des bornes : " + target.code() + " attend des valeurs.",
                    "Only a numeric question compares to bounds: " + target.code() + " expects values."));
        } else if (values && target.type().numeric()) {
            findings.add(finding(pointer,
                    "La question " + target.code() + " est numérique : comparez-la à des bornes.",
                    "Question " + target.code() + " is numeric: compare it to bounds."));
        } else if (values) {
            condition.values().stream()
                    .filter(value -> !admits(target, value))
                    .findFirst()
                    .ifPresent(value -> findings.add(finding(pointer,
                            "Valeur " + value + " impossible pour la question " + target.code() + ".",
                            "Value " + value + " is impossible for question " + target.code() + ".")));
        } else if (condition.minimum() != null && condition.maximum() != null
                && condition.minimum().compareTo(condition.maximum()) > 0) {
            findings.add(finding(pointer, "Le minimum dépasse le maximum.", "The minimum exceeds the maximum."));
        }
    }

    private static boolean admits(Question target, JsonNode value) {
        return switch (target.type()) {
            case BOOLEAN -> value.isBoolean();
            case LIST -> value.isString()
                    && target.options().stream().anyMatch(option -> option.value().equals(value.asString()));
            case TEXT, DATE -> value.isString();
            case NUMBER, AMOUNT -> false;
        };
    }

    private static Finding finding(String pointer, String fr, String en) {
        return new Finding(pointer, LocalizedMessage.of(fr, en));
    }
}
