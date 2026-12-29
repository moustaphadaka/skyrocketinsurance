package com.skyrocket.core.policy;

import com.skyrocket.core.product.Offer;
import com.skyrocket.core.product.Offer.OfferPlan;
import com.skyrocket.core.product.Offer.OfferQuestion;
import com.skyrocket.core.product.Offer.OfferQuestionnaire;
import com.skyrocket.core.product.QuestionnaireAnswers;
import com.skyrocket.kernel.error.BusinessException;
import com.skyrocket.kernel.error.ErrorCode;
import com.skyrocket.kernel.error.FieldViolation;
import com.skyrocket.kernel.error.LocalizedMessage;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import tools.jackson.databind.JsonNode;

/**
 * Changements d'un avenant (§5.6), sans effet : fusionne les réponses du contrat et les réponses changées, contrôle ce
 * qu'un avenant peut changer et dérive les variables tarifaires.
 *
 * <ul>
 *   <li>Avec un questionnaire, seules les réponses aux questions contractuelles changent (une réponse non contractuelle
 *       différente est refusée : remise, fractionnement) ; une réponse vide retire la réponse ; les réponses des
 *       questions masquées sont retirées ; les questions obligatoires posées doivent avoir une réponse.</li>
 *   <li>Sans questionnaire, les changements portent sur les variables de la version.</li>
 *   <li>La formule et les garanties optionnelles changent parmi celles de la version.</li>
 *   <li>Rien ne change : refusé.</li>
 * </ul>
 */
public final class EndorsementChanges {

    private static final String ANSWERS = "/answers";

    private EndorsementChanges() {}

    /** Réponse changée (ou variable, sans questionnaire) : avant et après, {@code null} pour une réponse absente. */
    public record Change(String question, JsonNode before, JsonNode after) {}

    /** Risque après l'avenant et ses changements de réponses, dans l'ordre d'affichage. */
    public record Result(String plan, List<String> options, Map<String, JsonNode> answers, Map<String, JsonNode> inputs,
            List<Change> changes) {

        public Result {
            options = List.copyOf(options);
            answers = java.util.Collections.unmodifiableMap(new LinkedHashMap<>(answers));
            inputs = java.util.Collections.unmodifiableMap(new LinkedHashMap<>(inputs));
            changes = List.copyOf(changes);
        }
    }

    /**
     * Applique les changements demandés au risque du contrat.
     *
     * @param newPlan formule demandée, {@code null} : inchangée
     * @param newOptions garanties optionnelles demandées, {@code null} : inchangées
     * @param changed réponses changées par code de question (variables sans questionnaire) ; une valeur nulle, JSON
     *     null ou un texte vide retire la réponse
     * @throws BusinessException 400 {@code VALIDATION_FAILED} : {@code /plan}, {@code /options/i},
     *     {@code /answers/<code>} ({@code UNKNOWN_FIELD}, {@code NOT_ALLOWED}, {@code REQUIRED}, type) ou
     *     {@code /answers} {@code NO_CHANGE}
     */
    public static Result apply(Offer offer, String plan, List<String> options, Map<String, JsonNode> inputs,
            Map<String, JsonNode> answers, String newPlan, List<String> newOptions, Map<String, JsonNode> changed) {
        List<FieldViolation> violations = new ArrayList<>();
        String nextPlan = newPlan == null ? plan : newPlan;
        List<String> nextOptions = newOptions == null ? options : newOptions;
        checkPlan(offer, nextPlan, nextOptions, violations);
        Map<String, JsonNode> nextAnswers;
        Map<String, JsonNode> nextInputs;
        List<Change> changes;
        OfferQuestionnaire questionnaire = offer.questionnaire();
        if (questionnaire == null) {
            nextAnswers = answers;
            nextInputs = variables(offer, inputs, changed, violations);
            changes = differences(new TreeSet<>(union(inputs, nextInputs)), inputs, nextInputs);
        } else {
            nextAnswers = questionnaireAnswers(questionnaire, answers, changed, violations);
            nextInputs = new LinkedHashMap<>();
            List<String> order = new ArrayList<>();
            for (OfferQuestion question : questionnaire.questions()) {
                order.add(question.code());
                JsonNode answer = nextAnswers.get(question.code());
                if (answer != null && question.variable() != null) {
                    nextInputs.put(question.variable(), answer);
                }
            }
            changes = differences(order, answers, nextAnswers);
        }
        throwIfAny(violations);
        if (changes.isEmpty() && nextPlan.equals(plan) && Set.copyOf(nextOptions).equals(Set.copyOf(options))) {
            violations.add(new FieldViolation(ANSWERS, "NO_CHANGE", LocalizedMessage.of(
                    "L'avenant ne change ni la déclaration, ni la formule, ni les garanties.",
                    "The endorsement changes neither the declaration, nor the plan, nor the coverages.")));
            throwIfAny(violations);
        }
        return new Result(nextPlan, nextOptions, nextAnswers, nextInputs, changes);
    }

    private static void checkPlan(Offer offer, String plan, List<String> options, List<FieldViolation> violations) {
        Optional<OfferPlan> found = offer.plans().stream().filter(candidate -> candidate.code().equals(plan)).findFirst();
        if (found.isEmpty()) {
            String allowed = String.join(", ", offer.plans().stream().map(OfferPlan::code).toList());
            violations.add(new FieldViolation("/plan", "UNKNOWN_VALUE", LocalizedMessage.of(
                    "Formule inconnue : " + plan + " (attendu : " + allowed + ").",
                    "Unknown plan: " + plan + " (expected: " + allowed + ").")));
            return;
        }
        List<String> optional = found.get().coverages().stream()
                .filter(coverage -> !coverage.included())
                .map(Offer.OfferCoverage::code)
                .toList();
        Set<String> seen = new LinkedHashSet<>();
        for (int i = 0; i < options.size(); i++) {
            String option = options.get(i);
            if (!optional.contains(option)) {
                violations.add(new FieldViolation("/options/" + i, "UNKNOWN_VALUE", LocalizedMessage.of(
                        "La formule " + plan + " ne propose pas l'option " + option + ".",
                        "Plan " + plan + " does not offer option " + option + ".")));
            } else if (!seen.add(option)) {
                violations.add(new FieldViolation("/options/" + i, "DUPLICATE", LocalizedMessage.of(
                        "Option en double : " + option + ".", "Duplicate option: " + option + ".")));
            }
        }
    }

    private static Map<String, JsonNode> questionnaireAnswers(OfferQuestionnaire questionnaire,
            Map<String, JsonNode> answers, Map<String, JsonNode> changed, List<FieldViolation> violations) {
        Map<String, OfferQuestion> byCode = new LinkedHashMap<>();
        questionnaire.questions().forEach(question -> byCode.put(question.code(), question));
        Map<String, JsonNode> merged = new LinkedHashMap<>(answers);
        changed.forEach((code, answer) -> {
            String pointer = ANSWERS + "/" + code;
            OfferQuestion question = byCode.get(code);
            JsonNode given = answered(answer) ? answer : null;
            if (question == null) {
                violations.add(new FieldViolation(pointer, "UNKNOWN_FIELD", LocalizedMessage.of(
                        "Question inconnue : " + code + ".", "Unknown question: " + code + ".")));
            } else if (Objects.equals(given, answers.get(code))) {
                return;
            } else if (!question.contractual()) {
                violations.add(new FieldViolation(pointer, "NOT_ALLOWED", LocalizedMessage.of(
                        "« " + question.label().fr() + " » n'est pas une déclaration du risque : elle ne change pas"
                                + " par avenant.",
                        "\"" + question.label().en() + "\" is not part of the risk declaration: it does not change"
                                + " through an endorsement.")));
            } else if (given == null) {
                merged.remove(code);
            } else {
                QuestionnaireAnswers.check(question, given, pointer)
                        .ifPresentOrElse(violations::add, () -> merged.put(code, given));
            }
        });
        Map<String, JsonNode> visible = new LinkedHashMap<>();
        for (OfferQuestion question : QuestionnaireAnswers.visible(questionnaire, merged)) {
            JsonNode answer = merged.get(question.code());
            if (answer != null) {
                visible.put(question.code(), answer);
            } else if (question.required()) {
                violations.add(new FieldViolation(ANSWERS + "/" + question.code(), "REQUIRED",
                        LocalizedMessage.of("Champ obligatoire.", "Required field.")));
            }
        }
        return visible;
    }

    private static Map<String, JsonNode> variables(Offer offer, Map<String, JsonNode> inputs,
            Map<String, JsonNode> changed, List<FieldViolation> violations) {
        Set<String> known = new LinkedHashSet<>(offer.variables().stream().map(Offer.OfferVariable::code).toList());
        Map<String, JsonNode> merged = new LinkedHashMap<>(inputs);
        changed.forEach((code, value) -> {
            if (!known.contains(code)) {
                violations.add(new FieldViolation(ANSWERS + "/" + code, "UNKNOWN_FIELD", LocalizedMessage.of(
                        "Variable inconnue : " + code + ".", "Unknown variable: " + code + ".")));
            } else if (answered(value)) {
                merged.put(code, value);
            } else {
                merged.remove(code);
            }
        });
        return merged;
    }

    private static List<Change> differences(Iterable<String> order, Map<String, JsonNode> before,
            Map<String, JsonNode> after) {
        List<Change> changes = new ArrayList<>();
        for (String code : order) {
            JsonNode previous = before.get(code);
            JsonNode next = after.get(code);
            if (!Objects.equals(previous, next)) {
                changes.add(new Change(code, previous, next));
            }
        }
        return changes;
    }

    private static Set<String> union(Map<String, JsonNode> first, Map<String, JsonNode> second) {
        Set<String> codes = new LinkedHashSet<>(first.keySet());
        codes.addAll(second.keySet());
        return codes;
    }

    private static boolean answered(JsonNode answer) {
        return answer != null && !answer.isNull() && !(answer.isString() && answer.asString().isBlank());
    }

    private static void throwIfAny(List<FieldViolation> violations) {
        if (!violations.isEmpty()) {
            throw new BusinessException(ErrorCode.VALIDATION_FAILED, LocalizedMessage.of(
                    "L'avenant est invalide (" + violations.size() + " erreur(s)) : voir errors.",
                    "The endorsement is invalid (" + violations.size() + " error(s)): see errors."),
                    List.copyOf(violations), List.of());
        }
    }
}
