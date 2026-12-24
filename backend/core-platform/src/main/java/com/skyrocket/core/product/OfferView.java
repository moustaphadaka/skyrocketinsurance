package com.skyrocket.core.product;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.skyrocket.core.common.web.Link;
import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import tools.jackson.databind.JsonNode;

/** Offre de vente ({@code ProductOffer} du contrat), libellés dans la langue de la réponse. */
record OfferView(
        String productCode,
        String productName,
        String versionNumber,
        String jurisdiction,
        String currency,
        List<PlanView> plans,
        List<VariableView> variables,
        @JsonInclude(JsonInclude.Include.NON_NULL) String termVariable,
        @JsonInclude(JsonInclude.Include.NON_NULL) String instalmentVariable,
        @JsonInclude(JsonInclude.Include.NON_NULL) QuestionnaireView questionnaire,
        Map<String, Link> _links) {

    static OfferView of(Offer offer, String language, Map<String, Link> links) {
        return new OfferView(
                offer.productCode(),
                offer.productName().in(language),
                offer.versionNumber(),
                offer.jurisdiction(),
                offer.currency(),
                offer.plans().stream()
                        .map(plan -> new PlanView(
                                plan.code(),
                                plan.name().in(language),
                                plan.coverages().stream()
                                        .map(coverage -> new CoverageView(
                                                coverage.code(),
                                                coverage.name().in(language),
                                                coverage.included(),
                                                coverage.mandatoryByLaw()))
                                        .toList()))
                        .toList(),
                offer.variables().stream()
                        .map(variable -> new VariableView(
                                variable.code(),
                                variable.label().in(language),
                                variable.type(),
                                variable.values(),
                                plain(variable.minimum()),
                                plain(variable.maximum()),
                                variable.adjustment()))
                        .toList(),
                offer.termVariable(),
                offer.instalmentVariable(),
                offer.questionnaire() == null ? null : QuestionnaireView.of(offer.questionnaire(), language),
                links);
    }

    private static String plain(BigDecimal value) {
        return value == null ? null : value.stripTrailingZeros().toPlainString();
    }

    record PlanView(String code, String name, List<CoverageView> coverages) {}

    record QuestionnaireView(List<StepView> steps, List<QuestionView> questions) {

        static QuestionnaireView of(Offer.OfferQuestionnaire questionnaire, String language) {
            return new QuestionnaireView(
                    questionnaire.steps().stream()
                            .map(step -> new StepView(step.code(), step.title().in(language), step.purpose()))
                            .toList(),
                    questionnaire.questions().stream()
                            .map(question -> new QuestionView(
                                    question.code(),
                                    question.step(),
                                    question.type(),
                                    question.label().in(language),
                                    question.help() == null ? null : question.help().in(language),
                                    question.required(),
                                    question.contractual(),
                                    question.variable(),
                                    question.options().isEmpty()
                                            ? null
                                            : question.options().stream()
                                                    .map(option -> new OptionView(
                                                            option.value(), option.label().in(language)))
                                                    .toList(),
                                    plain(question.minimum()),
                                    plain(question.maximum()),
                                    question.maxLength(),
                                    question.showIf().isEmpty()
                                            ? null
                                            : question.showIf().stream()
                                                    .map(condition -> new ConditionView(
                                                            condition.question(),
                                                            condition.values(),
                                                            plain(condition.minimum()),
                                                            plain(condition.maximum())))
                                                    .toList()))
                            .toList());
        }
    }

    record StepView(String code, String title, String purpose) {}

    @JsonInclude(JsonInclude.Include.NON_NULL)
    record QuestionView(
            String code,
            String step,
            String type,
            String label,
            String help,
            boolean required,
            boolean contractual,
            String variable,
            List<OptionView> options,
            String minimum,
            String maximum,
            Integer maxLength,
            List<ConditionView> showIf) {}

    record OptionView(String value, String label) {}

    @JsonInclude(JsonInclude.Include.NON_NULL)
    record ConditionView(String question, List<JsonNode> values, String minimum, String maximum) {}

    record CoverageView(String code, String name, boolean included, boolean mandatoryByLaw) {}

    record VariableView(
            String code,
            String label,
            String type,
            List<String> values,
            @JsonInclude(JsonInclude.Include.NON_NULL) String minimum,
            @JsonInclude(JsonInclude.Include.NON_NULL) String maximum,
            boolean adjustment) {}
}
