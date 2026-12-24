package com.skyrocket.core.quote;

import com.skyrocket.core.product.Offer;
import com.skyrocket.core.product.Offer.OfferQuestion;
import com.skyrocket.core.product.Offer.OfferQuestionnaire;
import com.skyrocket.core.product.QuestionnaireAnswers;
import com.skyrocket.kernel.error.BusinessException;
import com.skyrocket.kernel.error.FieldViolation;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;
import tools.jackson.databind.JsonNode;

/**
 * Le questionnaire au devis : réponses contrôlées et réduites aux questions posées, variables tirées des réponses des
 * questions liées, réponses obligatoires exigées avant la tarification, erreurs des variables rapportées sous leur
 * question, et déclaration archivée à l'émission.
 */
final class QuoteAnswers {

    private static final String INPUTS = "/inputs/";
    private static final String ANSWERS = "/answers/";

    private QuoteAnswers() {}

    /** Saisie retenue : réponses des questions posées et variables qui en découlent. */
    record Declared(Map<String, JsonNode> inputs, Map<String, JsonNode> answers) {}

    /**
     * Contrôle la saisie contre l'offre : une version à questionnaire se déclare par ses réponses (variables refusées,
     * question inconnue refusée, chaque réponse contrôlée selon son type), une version sans questionnaire par ses
     * variables (réponses refusées). Une réponse null ou un texte vide est une question sans réponse ; la réponse d'une
     * question masquée est retirée.
     */
    static Declared declare(QuoteInput input, Offer offer, QuoteRequests.Violations violations) {
        if (offer == null) {
            return new Declared(input.inputs(), Map.of());
        }
        OfferQuestionnaire questionnaire = offer.questionnaire();
        if (questionnaire == null) {
            if (!input.answers().isEmpty()) {
                violations.add("/answers", "INVALID_VALUE",
                        "Cette version n'a pas de questionnaire : envoyez les variables (inputs).",
                        "This version has no questionnaire: send the variables (inputs).");
            }
            return new Declared(input.inputs(), Map.of());
        }
        if (!input.inputs().isEmpty()) {
            violations.add("/inputs", "INVALID_VALUE",
                    "Cette version se déclare par son questionnaire : envoyez les réponses (answers).",
                    "This version is declared through its questionnaire: send the answers.");
        }
        Map<String, OfferQuestion> byCode = questionnaire.questions().stream()
                .collect(Collectors.toMap(OfferQuestion::code, Function.identity()));
        Map<String, JsonNode> given = new LinkedHashMap<>();
        input.answers().forEach((code, answer) -> {
            OfferQuestion question = byCode.get(code);
            if (question == null) {
                violations.add(ANSWERS + code, "UNKNOWN_FIELD", "Question inconnue : " + code + ".",
                        "Unknown question: " + code + ".");
            } else if (answered(answer)) {
                QuestionnaireAnswers.check(question, answer, ANSWERS + code).ifPresentOrElse(
                        violations::add, () -> given.put(code, answer));
            }
        });
        Map<String, JsonNode> answers = new LinkedHashMap<>();
        Map<String, JsonNode> inputs = new LinkedHashMap<>();
        for (OfferQuestion question : QuestionnaireAnswers.visible(questionnaire, given)) {
            JsonNode answer = given.get(question.code());
            if (answer != null) {
                answers.put(question.code(), answer);
                if (question.variable() != null) {
                    inputs.put(question.variable(), answer);
                }
            }
        }
        return new Declared(inputs, answers);
    }

    private static boolean answered(JsonNode answer) {
        return answer != null && !answer.isNull() && !(answer.isString() && answer.asString().isBlank());
    }

    /** 400 : une violation {@code REQUIRED} par question posée, obligatoire et sans réponse, dans l'ordre d'affichage. */
    static void requireAnswers(Quote quote, Offer offer) {
        if (offer.questionnaire() == null) {
            return;
        }
        QuoteRequests.Violations violations = new QuoteRequests.Violations();
        for (OfferQuestion question : QuestionnaireAnswers.visible(offer.questionnaire(), quote.answers())) {
            if (question.required() && !quote.answers().containsKey(question.code())) {
                violations.required(ANSWERS + question.code());
            }
        }
        violations.throwIfAny();
    }

    /** Pointeur d'une variable : {@code /answers/<question liée>} avec un questionnaire, sinon {@code /inputs/<variable>}. */
    static String pointer(Offer offer, String variable) {
        OfferQuestion question = offer.questionnaire() == null ? null : offer.questionnaire().askingFor(variable);
        return question == null ? INPUTS + variable : ANSWERS + question.code();
    }

    /** Le refus, ses violations sur {@code /inputs/<variable>} rapportées sous la question liée. */
    static BusinessException underQuestions(BusinessException refused, Offer offer) {
        if (offer.questionnaire() == null || refused.violations().isEmpty()) {
            return refused;
        }
        List<FieldViolation> violations = refused.violations().stream()
                .map(violation -> new FieldViolation(remap(violation.pointer(), offer), violation.code(),
                        violation.message()))
                .toList();
        BusinessException remapped =
                new BusinessException(refused.code(), refused.detail(), violations, refused.remediation());
        remapped.setStackTrace(refused.getStackTrace());
        return remapped;
    }

    private static String remap(String pointer, Offer offer) {
        if (pointer == null || !pointer.startsWith(INPUTS)) {
            return pointer;
        }
        String rest = pointer.substring(INPUTS.length());
        int slash = rest.indexOf('/');
        String variable = slash < 0 ? rest : rest.substring(0, slash);
        OfferQuestion question = offer.questionnaire().askingFor(variable);
        return question == null ? pointer : ANSWERS + question.code() + (slash < 0 ? "" : rest.substring(slash));
    }

    /**
     * Déclaration du devis à l'émission : questions posées et répondues, dans l'ordre d'affichage (nature de l'étape,
     * libellé, réponse, libellé de l'option, portée contractuelle) ; sans questionnaire, les variables de l'offre
     * (nature {@code SALE} pour la remise, la durée et le fractionnement, {@code RISK} et contractuelles sinon).
     */
    static Quote.Declaration declaration(Quote quote, Offer offer, Instant at) {
        List<Quote.DeclaredAnswer> declared = new ArrayList<>();
        OfferQuestionnaire questionnaire = offer.questionnaire();
        if (questionnaire != null) {
            Map<String, String> purposes = questionnaire.steps().stream()
                    .collect(Collectors.toMap(Offer.OfferStep::code, Offer.OfferStep::purpose));
            for (OfferQuestion question : QuestionnaireAnswers.visible(questionnaire, quote.answers())) {
                JsonNode answer = quote.answers().get(question.code());
                if (answer == null) {
                    continue;
                }
                Offer.OfferOption option = answer.isString() ? question.option(answer.asString()) : null;
                declared.add(new Quote.DeclaredAnswer(question.code(), purposes.get(question.step()), question.label(),
                        answer, option == null ? null : option.label(), question.contractual()));
            }
            return new Quote.Declaration(at, declared);
        }
        Set<String> sale = new HashSet<>();
        if (offer.termVariable() != null) {
            sale.add(offer.termVariable());
        }
        if (offer.instalmentVariable() != null) {
            sale.add(offer.instalmentVariable());
        }
        for (Offer.OfferVariable variable : offer.variables()) {
            JsonNode answer = quote.inputs().get(variable.code());
            if (answer == null) {
                continue;
            }
            boolean risk = !variable.adjustment() && !sale.contains(variable.code());
            declared.add(new Quote.DeclaredAnswer(variable.code(), risk ? "RISK" : "SALE", variable.label(), answer,
                    null, risk));
        }
        return new Quote.Declaration(at, declared);
    }
}
