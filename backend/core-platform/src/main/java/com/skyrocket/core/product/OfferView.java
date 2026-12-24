package com.skyrocket.core.product;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.skyrocket.core.common.web.Link;
import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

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
                links);
    }

    private static String plain(BigDecimal value) {
        return value == null ? null : value.stripTrailingZeros().toPlainString();
    }

    record PlanView(String code, String name, List<CoverageView> coverages) {}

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
