package com.skyrocket.core.product.studio.definition;

import java.util.ArrayList;
import java.util.List;

/**
 * Questionnaire d'une version de produit (§4.2) : étapes dans l'ordre d'affichage, questions rattachées à une étape.
 * Les questions s'affichent étape par étape, puis dans l'ordre de la liste ; le contrôle {@code QUESTIONNAIRE}
 * (§4.5 n°8) en vérifie le sens.
 */
public record Questionnaire(List<QuestionnaireStep> steps, List<Question> questions) {

    public Questionnaire {
        steps = List.copyOf(steps);
        questions = List.copyOf(questions);
    }

    /** Questions dans l'ordre d'affichage : étape par étape, puis dans l'ordre de la liste ; étape inconnue en dernier. */
    public List<Question> displayOrder() {
        List<Question> ordered = new ArrayList<>();
        for (QuestionnaireStep step : steps) {
            questions.stream().filter(question -> step.code().equals(question.step())).forEach(ordered::add);
        }
        questions.stream().filter(question -> !ordered.contains(question)).forEach(ordered::add);
        return List.copyOf(ordered);
    }
}
