package com.skyrocket.core.product.studio;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.skyrocket.core.product.studio.ProductStudioService.VersionPricing;
import com.skyrocket.core.product.studio.checks.Finding;
import com.skyrocket.core.product.studio.definition.PricingTest;
import com.skyrocket.core.product.studio.pricing.TestOutcome;
import com.skyrocket.core.product.studio.pricing.TestReport;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Résultats des jeux de tests d'une version ({@code TestResults} du contrat), messages dans la langue demandée. */
record TestResults(String status, List<Outcome> outcomes, List<FindingView> findings, List<FindingView> uncovered) {

    static TestResults of(VersionPricing priced, String language) {
        TestReport report = priced.evaluation().report();
        if (!report.runnable()) {
            return new TestResults(
                    "NOT_RUNNABLE", List.of(), views(priced.evaluation().compiled().findings(), language), List.of());
        }
        List<PricingTest> tests = priced.definition().pricing().tests();
        List<Outcome> outcomes = new ArrayList<>();
        for (int i = 0; i < report.outcomes().size(); i++) {
            outcomes.add(Outcome.of(tests.get(i), report.outcomes().get(i), language));
        }
        return new TestResults(
                report.passed() ? "PASSED" : "FAILED",
                outcomes,
                views(report.general(), language),
                views(report.uncovered(), language));
    }

    private static List<FindingView> views(List<Finding> findings, String language) {
        return findings.stream().map(finding -> new FindingView(finding.pointer(), finding.message().in(language))).toList();
    }

    record FindingView(String pointer, String message) {}

    record Amounts(Map<String, String> coverages, String total) {

        static Amounts of(Map<String, BigDecimal> coverages, BigDecimal total) {
            Map<String, String> plain = new LinkedHashMap<>();
            coverages.forEach((coverage, amount) -> plain.put(coverage, amount.toPlainString()));
            return new Amounts(plain, total.toPlainString());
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
                    Amounts.of(test.expectedCoverages(), test.expectedTotal()),
                    outcome.actualTotal() == null ? null : Amounts.of(outcome.actualCoverages(), outcome.actualTotal()),
                    views(outcome.findings(), language));
        }
    }
}
