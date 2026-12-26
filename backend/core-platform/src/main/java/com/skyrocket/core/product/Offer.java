package com.skyrocket.core.product;

import java.math.BigDecimal;
import java.util.List;
import tools.jackson.databind.JsonNode;

/**
 * Offre de vente d'une version publiée : formules dans l'ordre de la définition, garanties incluses ou
 * optionnelles, variables tarifaires à saisir, variables de durée et de fractionnement s'il y en a, et questionnaire
 * (null sans questionnaire : la vente demande alors chaque variable). L'empreinte de la version (SHA-256 de sa définition
 * canonique) identifie les conditions vendues dans le dossier de preuve.
 */
public record Offer(
        String productCode,
        LocalizedText productName,
        String versionNumber,
        String jurisdiction,
        String currency,
        List<OfferPlan> plans,
        List<OfferVariable> variables,
        String termVariable,
        String instalmentVariable,
        OfferQuestionnaire questionnaire,
        String fingerprint) {

    public Offer {
        plans = List.copyOf(plans);
        variables = List.copyOf(variables);
    }

    /** Offre sans questionnaire ni empreinte. */
    public Offer(
            String productCode,
            LocalizedText productName,
            String versionNumber,
            String jurisdiction,
            String currency,
            List<OfferPlan> plans,
            List<OfferVariable> variables,
            String termVariable,
            String instalmentVariable) {
        this(productCode, productName, versionNumber, jurisdiction, currency, plans, variables, termVariable,
                instalmentVariable, null, null);
    }

    /** Questionnaire de l'offre : étapes, et questions dans l'ordre d'affichage (étape par étape). */
    public record OfferQuestionnaire(List<OfferStep> steps, List<OfferQuestion> questions) {

        public OfferQuestionnaire {
            steps = List.copyOf(steps);
            questions = List.copyOf(questions);
        }

        /** Question liée à la variable {@code variable}, ou null. */
        public OfferQuestion askingFor(String variable) {
            return questions.stream().filter(question -> variable.equals(question.variable())).findFirst().orElse(null);
        }
    }

    /** Étape : code, titre, nature (NEED, RISK, SALE). */
    public record OfferStep(String code, LocalizedText title, String purpose) {}

    /**
     * Question : type (TEXT, NUMBER, AMOUNT, DATE, LIST, BOOLEAN), libellé et aide, obligatoire, portée contractuelle,
     * variable liée, options, bornes (celles de la variable pour une question liée), longueur maximale d'un texte,
     * conditions d'affichage.
     */
    public record OfferQuestion(
            String code,
            String step,
            String type,
            LocalizedText label,
            LocalizedText help,
            boolean required,
            boolean contractual,
            String variable,
            List<OfferOption> options,
            BigDecimal minimum,
            BigDecimal maximum,
            Integer maxLength,
            List<OfferCondition> showIf) {

        public OfferQuestion {
            options = options == null ? List.of() : List.copyOf(options);
            showIf = showIf == null ? List.of() : List.copyOf(showIf);
        }

        /** Option dont la valeur est {@code value}, ou null. */
        public OfferOption option(String value) {
            return options.stream().filter(option -> option.value().equals(value)).findFirst().orElse(null);
        }
    }

    /** Option d'une liste : valeur et libellé. */
    public record OfferOption(String value, LocalizedText label) {}

    /** Condition d'affichage : valeurs admises (null pour des bornes), ou bornes incluses d'une réponse numérique. */
    public record OfferCondition(String question, List<JsonNode> values, BigDecimal minimum, BigDecimal maximum) {

        public OfferCondition {
            values = values == null ? null : List.copyOf(values);
        }
    }

    /** Formule et ses garanties. */
    public record OfferPlan(String code, LocalizedText name, List<OfferCoverage> coverages) {

        public OfferPlan {
            coverages = List.copyOf(coverages);
        }
    }

    /** Garantie d'une formule : incluse, ou optionnelle (à demander) ; obligation légale. */
    public record OfferCoverage(String code, LocalizedText name, boolean included, boolean mandatoryByLaw) {}

    /**
     * Variable tarifaire : type (NUMBER, TEXT, BOOLEAN), valeurs admises, bornes ; {@code adjustment} quand une étape
     * {@code ADJUSTMENT} la lit (remise ou majoration en pourcentage, ADR-0027).
     */
    public record OfferVariable(
            String code,
            LocalizedText label,
            String type,
            List<String> values,
            BigDecimal minimum,
            BigDecimal maximum,
            boolean adjustment) {

        public OfferVariable {
            values = List.copyOf(values);
        }

        /** Variable qui n'est lue par aucune étape d'ajustement. */
        public OfferVariable(
                String code, LocalizedText label, String type, List<String> values, BigDecimal minimum, BigDecimal maximum) {
            this(code, label, type, values, minimum, maximum, false);
        }
    }
}
