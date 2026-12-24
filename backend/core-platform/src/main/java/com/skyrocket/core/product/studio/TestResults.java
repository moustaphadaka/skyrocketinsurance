package com.skyrocket.core.product.studio;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.skyrocket.core.product.studio.ProductStudioService.VersionPricing;
import com.skyrocket.core.product.studio.checks.Finding;
import com.skyrocket.core.product.studio.definition.PricingProperty;
import com.skyrocket.core.product.studio.definition.PricingTest;
import com.skyrocket.core.product.studio.pricing.PropertyOutcome;
import com.skyrocket.core.product.studio.pricing.TestOutcome;
import com.skyrocket.core.product.studio.pricing.TestReport;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Résultats des jeux de tests et des tests de propriétés d'une version ({@code TestResults} du contrat), messages
 * dans la langue demandée ;
 * {@code pack} est le pack juridictionnel en vigueur à la date de référence (absent sans pack).
 */
record TestResults(
        String status,
        @JsonInclude(JsonInclude.Include.NON_NULL) PackReference pack,
        List<Outcome> outcomes,
        List<FindingView> findings,
        List<FindingView> uncovered,
        List<Property> properties) {

    static TestResults of(VersionPricing priced, String language) {
        TestReport report = priced.evaluation().report();
        PackReference pack = PackReference.of(priced.context().pack());
        if (!report.runnable()) {
            return new TestResults(
                    "NOT_RUNNABLE",
                    pack,
                    List.of(),
                    views(priced.evaluation().compiled().findings(), language),
                    List.of(),
                    List.of());
        }
        List<PricingTest> tests = priced.definition().pricing().tests();
        List<Outcome> outcomes = new ArrayList<>();
        for (int i = 0; i < report.outcomes().size(); i++) {
            outcomes.add(Outcome.of(tests.get(i), report.outcomes().get(i), language));
        }
        return new TestResults(
                report.passed() ? "PASSED" : "FAILED",
                pack,
                outcomes,
                views(report.general(), language),
                views(report.uncovered(), language),
                properties(priced.definition().pricing().properties(), report.properties(), language));
    }

    private static List<Property> properties(
            List<PricingProperty> properties, List<PropertyOutcome> outcomes, String language) {
        List<Property> views = new ArrayList<>();
        for (int i = 0; i < outcomes.size(); i++) {
            PricingProperty property = properties.get(i);
            PropertyOutcome outcome = outcomes.get(i);
            views.add(new Property(
                    outcome.code(),
                    property.label() == null ? null : property.label().in(language),
                    outcome.passed(),
                    views(outcome.findings(), language)));
        }
        return views;
    }

    /** Résultat d'un test de propriété : réussi ou non, et ses constats. */
    record Property(
            String code,
            @JsonInclude(JsonInclude.Include.NON_NULL) String label,
            boolean passed,
            List<FindingView> findings) {}

    private static List<FindingView> views(List<Finding> findings, String language) {
        return findings.stream().map(finding -> new FindingView(finding.pointer(), finding.message().in(language))).toList();
    }

    record FindingView(String pointer, String message) {}

    /** Primes par garantie, total net et prime TTC (absente quand elle n'est ni attendue ni calculée). */
    record Amounts(
            Map<String, String> coverages,
            String total,
            @JsonInclude(JsonInclude.Include.NON_NULL) String invoiceTotal) {

        static Amounts of(Map<String, BigDecimal> coverages, BigDecimal total, BigDecimal invoiceTotal) {
            Map<String, String> plain = new LinkedHashMap<>();
            coverages.forEach((coverage, amount) -> plain.put(coverage, amount.toPlainString()));
            return new Amounts(plain, total.toPlainString(), invoiceTotal == null ? null : invoiceTotal.toPlainString());
        }
    }

    record Outcome(
            String code,
            @JsonInclude(JsonInclude.Include.NON_NULL) String label,
            boolean passed,
            Amounts expected,
            @JsonInclude(JsonInclude.Include.NON_NULL) Amounts actual,
            List<FindingView> findings) {

        static Outcome of(PricingTest test, TestOutcome outcome, String language) {
            return new Outcome(
                    test.code(),
                    test.label() == null ? null : test.label().in(language),
                    outcome.passed(),
                    Amounts.of(test.expectedCoverages(), test.expectedTotal(), test.expectedInvoiceTotal()),
                    outcome.actualTotal() == null
                            ? null
                            : Amounts.of(outcome.actualCoverages(), outcome.actualTotal(), outcome.actualInvoiceTotal()),
                    views(outcome.findings(), language));
        }
    }
}
