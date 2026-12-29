package com.skyrocket.core.policy;

import com.skyrocket.core.policy.EndorsementChanges.Change;
import com.skyrocket.core.product.Offer;
import com.skyrocket.core.product.Offer.OfferQuestion;
import com.skyrocket.core.product.Offer.OfferQuestionnaire;
import com.skyrocket.core.product.QuestionnaireAnswers;
import com.skyrocket.kernel.error.BusinessException;
import com.skyrocket.kernel.error.ErrorCode;
import com.skyrocket.kernel.error.FieldViolation;
import com.skyrocket.kernel.error.LocalizedMessage;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import tools.jackson.databind.JsonNode;

/**
 * Changements d'un renouvellement (§5.6, §5.7), sans effet : reprend le risque du contrat sur l'offre de la version de
 * renouvellement et n'y laisse changer que les conditions de vente.
 *
 * <ul>
 *   <li>Avec un questionnaire, une réponse change si la question n'est pas contractuelle (remise, fractionnement,
 *       durée) ou si le contrat n'y a pas répondu (question ajoutée par une nouvelle version) ; une réponse
 *       contractuelle différente est refusée (elle change par avenant). Les réponses reprises sont re-contrôlées : les
 *       questions masquées perdent leur réponse, les obligatoires posées en exigent une.</li>
 *   <li>Sans questionnaire, les changements portent sur les variables de la version ; les variables qu'elle ne connaît
 *       plus ne sont pas reprises.</li>
 *   <li>Aucun changement : renouvellement à l'identique.</li>
 * </ul>
 */
public final class RenewalChanges {

    private static final String ANSWERS = "/answers";

    private RenewalChanges() {}

    /** Réponses et variables du nouveau terme, et réponses (ou variables) changées dans l'ordre d'affichage. */
    public record Result(Map<String, JsonNode> answers, Map<String, JsonNode> inputs, List<Change> changes) {

        public Result {
            answers = Collections.unmodifiableMap(new LinkedHashMap<>(answers));
            inputs = Collections.unmodifiableMap(new LinkedHashMap<>(inputs));
            changes = List.copyOf(changes);
        }
    }

    /**
     * Applique les conditions revues au risque du contrat.
     *
     * @param changed réponses changées par code de question (variables sans questionnaire), nul ou vide : aucune ;
     *     une valeur nulle, JSON null ou un texte vide retire la réponse
     * @throws BusinessException 400 {@code VALIDATION_FAILED} : {@code /answers/<code>} ({@code UNKNOWN_FIELD},
     *     {@code NOT_ALLOWED}, {@code REQUIRED}, type)
     */
    public static Result apply(Offer offer, Map<String, JsonNode> inputs, Map<String, JsonNode> answers,
            Map<String, JsonNode> changed) {
        Map<String, JsonNode> requested = changed == null ? Map.of() : changed;
        List<FieldViolation> violations = new ArrayList<>();
        OfferQuestionnaire questionnaire = offer.questionnaire();
        Result result;
        if (questionnaire == null) {
            Map<String, JsonNode> nextInputs = variables(offer, inputs, requested, violations);
            Set<String> order = new LinkedHashSet<>(inputs.keySet());
            order.addAll(nextInputs.keySet());
            result = new Result(Map.of(), nextInputs, differences(order, inputs, nextInputs));
        } else {
            Map<String, JsonNode> nextAnswers = questionnaireAnswers(questionnaire, answers, requested, violations);
            Map<String, JsonNode> nextInputs = new LinkedHashMap<>();
            List<String> order = new ArrayList<>();
            for (OfferQuestion question : questionnaire.questions()) {
                order.add(question.code());
                JsonNode answer = nextAnswers.get(question.code());
                if (answer != null && question.variable() != null) {
                    nextInputs.put(question.variable(), answer);
                }
            }
            result = new Result(nextAnswers, nextInputs, differences(order, answers, nextAnswers));
        }
        if (!violations.isEmpty()) {
            throw new BusinessException(ErrorCode.VALIDATION_FAILED, LocalizedMessage.of(
                    "Le renouvellement est invalide (" + violations.size() + " erreur(s)) : voir errors.",
                    "The renewal is invalid (" + violations.size() + " error(s)): see errors."),
                    List.copyOf(violations), List.of());
        }
        return result;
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
            JsonNode current = answers.get(code);
            if (question == null) {
                violations.add(new FieldViolation(pointer, "UNKNOWN_FIELD", LocalizedMessage.of(
                        "Question inconnue : " + code + ".", "Unknown question: " + code + ".")));
            } else if (Objects.equals(given, current)) {
                return;
            } else if (question.contractual() && current != null) {
                violations.add(new FieldViolation(pointer, "NOT_ALLOWED", LocalizedMessage.of(
                        "« " + question.label().fr() + " » fait partie de la déclaration du risque : elle ne change pas"
                                + " au renouvellement. Modifiez le contrat par avenant.",
                        "\"" + question.label().en() + "\" is part of the risk declaration: it does not change at"
                                + " renewal. Endorse the policy instead.")));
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
        Map<String, JsonNode> merged = new LinkedHashMap<>();
        inputs.forEach((code, value) -> {
            if (known.contains(code)) {
                merged.put(code, value);
            }
        });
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

    private static boolean answered(JsonNode answer) {
        return answer != null && !answer.isNull() && !(answer.isString() && answer.asString().isBlank());
    }
}
