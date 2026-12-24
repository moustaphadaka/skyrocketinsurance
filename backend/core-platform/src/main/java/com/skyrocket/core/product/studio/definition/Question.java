package com.skyrocket.core.product.studio.definition;

import com.skyrocket.core.product.LocalizedText;
import java.math.BigDecimal;
import java.util.List;

/**
 * Question du questionnaire (§4.2) : code (identifiant, clé de la réponse), étape, type, libellé et aide bilingues,
 * obligatoire ou non, portée contractuelle (libellé et réponse archivés avec le devis et le contrat), variable
 * tarifaire liée (facultative), options d'une liste, bornes d'un nombre, longueur d'un texte, conditions
 * d'affichage (toutes doivent tenir).
 */
public record Question(
        String code,
        String step,
        QuestionType type,
        LocalizedText label,
        LocalizedText help,
        boolean required,
        boolean contractual,
        String variable,
        List<QuestionOption> options,
        BigDecimal minimum,
        BigDecimal maximum,
        Integer maxLength,
        List<QuestionCondition> showIf) {

    public Question {
        options = options == null ? List.of() : List.copyOf(options);
        showIf = showIf == null ? List.of() : List.copyOf(showIf);
    }
}
