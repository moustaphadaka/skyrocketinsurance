package com.skyrocket.core.product;

import com.skyrocket.core.product.Offer.OfferCondition;
import com.skyrocket.core.product.Offer.OfferQuestion;
import com.skyrocket.core.product.Offer.OfferQuestionnaire;
import com.skyrocket.kernel.error.FieldViolation;
import com.skyrocket.kernel.error.LocalizedMessage;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import tools.jackson.databind.JsonNode;

/**
 * Règles du questionnaire communes à la vente et au devis : quelles questions sont posées, et si une réponse a la
 * forme attendue. Une condition d'affichage porte sur une question posée avant ; elle est fausse si cette question
 * est masquée ou sans réponse. Les mêmes règles s'évaluent côté écran ({@code @skyrocket/questionnaire}).
 */
public final class QuestionnaireAnswers {

    /** Longueur maximale d'une réponse texte sans {@code maxLength}. */
    public static final int DEFAULT_MAX_LENGTH = 200;

    private QuestionnaireAnswers() {}

    /** Questions posées, dans l'ordre d'affichage, au vu des réponses. */
    public static List<OfferQuestion> visible(OfferQuestionnaire questionnaire, Map<String, JsonNode> answers) {
        List<OfferQuestion> visible = new ArrayList<>();
        Set<String> shown = new HashSet<>();
        for (OfferQuestion question : questionnaire.questions()) {
            if (question.showIf().stream().allMatch(condition -> holds(condition, shown, answers))) {
                visible.add(question);
                shown.add(question.code());
            }
        }
        return List.copyOf(visible);
    }

    private static boolean holds(OfferCondition condition, Set<String> shown, Map<String, JsonNode> answers) {
        JsonNode answer = answers.get(condition.question());
        if (!shown.contains(condition.question()) || answer == null || answer.isNull()) {
            return false;
        }
        if (condition.values() != null) {
            return condition.values().contains(answer);
        }
        if (!answer.isNumber()) {
            return false;
        }
        BigDecimal value = answer.decimalValue();
        return (condition.minimum() == null || value.compareTo(condition.minimum()) >= 0)
                && (condition.maximum() == null || value.compareTo(condition.maximum()) <= 0);
    }

    /**
     * Réponse de la forme attendue : nombre JSON dans les bornes ({@code NUMBER}, {@code AMOUNT}), option connue
     * ({@code LIST}), booléen, date ISO, texte dans sa longueur ; sinon la violation sous {@code pointer}.
     */
    public static Optional<FieldViolation> check(OfferQuestion question, JsonNode answer, String pointer) {
        return switch (question.type()) {
            case "NUMBER", "AMOUNT" -> number(question, answer, pointer);
            case "BOOLEAN" -> answer.isBoolean() ? Optional.empty() : invalidType(pointer, "Oui ou non attendu.", "Yes or no expected.");
            case "LIST" -> !answer.isString()
                    ? invalidType(pointer, "Option attendue.", "Option expected.")
                    : question.option(answer.asString()) == null
                            ? violation(pointer, "INVALID_VALUE", "Option inconnue : " + answer.asString() + ".",
                                    "Unknown option: " + answer.asString() + ".")
                            : Optional.empty();
            case "DATE" -> date(answer, pointer);
            default -> text(question, answer, pointer);
        };
    }

    private static Optional<FieldViolation> number(OfferQuestion question, JsonNode answer, String pointer) {
        if (!answer.isNumber()) {
            return invalidType(pointer, "Nombre attendu.", "Number expected.");
        }
        BigDecimal value = answer.decimalValue();
        if ((question.minimum() != null && value.compareTo(question.minimum()) < 0)
                || (question.maximum() != null && value.compareTo(question.maximum()) > 0)) {
            String range = range(question.minimum(), question.maximum());
            return violation(pointer, "OUT_OF_RANGE", "Valeur hors bornes : " + range + ".",
                    "Value out of range: " + range + ".");
        }
        return Optional.empty();
    }

    private static String range(BigDecimal minimum, BigDecimal maximum) {
        String low = minimum == null ? "…" : minimum.stripTrailingZeros().toPlainString();
        String high = maximum == null ? "…" : maximum.stripTrailingZeros().toPlainString();
        return "[" + low + " ; " + high + "]";
    }

    private static Optional<FieldViolation> date(JsonNode answer, String pointer) {
        if (answer.isString()) {
            try {
                LocalDate.parse(answer.asString());
                return Optional.empty();
            } catch (DateTimeParseException e) {
                // date illisible : signalée ci-dessous
            }
        }
        return invalidType(pointer, "Date attendue (AAAA-MM-JJ).", "Date expected (YYYY-MM-DD).");
    }

    private static Optional<FieldViolation> text(OfferQuestion question, JsonNode answer, String pointer) {
        if (!answer.isString()) {
            return invalidType(pointer, "Texte attendu.", "Text expected.");
        }
        int max = question.maxLength() == null ? DEFAULT_MAX_LENGTH : question.maxLength();
        if (answer.asString().length() > max) {
            return violation(pointer, "TOO_LONG", max + " caractères au plus.", max + " characters at most.");
        }
        return Optional.empty();
    }

    private static Optional<FieldViolation> invalidType(String pointer, String fr, String en) {
        return violation(pointer, "INVALID_TYPE", fr, en);
    }

    private static Optional<FieldViolation> violation(String pointer, String code, String fr, String en) {
        return Optional.of(new FieldViolation(pointer, code, LocalizedMessage.of(fr, en)));
    }
}
