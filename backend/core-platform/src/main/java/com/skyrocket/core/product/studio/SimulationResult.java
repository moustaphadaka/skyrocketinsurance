package com.skyrocket.core.product.studio;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.skyrocket.core.product.studio.pricing.CoveragePremium;
import com.skyrocket.core.product.studio.pricing.PricingResult;
import com.skyrocket.core.product.studio.pricing.TraceStep;
import java.math.BigDecimal;
import java.util.List;

/** Résultat d'une simulation ({@code SimulationResult} du contrat) : montants en chaînes décimales. */
record SimulationResult(String currency, String plan, List<CoverageView> coverages, Amount total) {

    static SimulationResult of(PricingResult result) {
        String currency = result.currency().name();
        return new SimulationResult(
                currency,
                result.plan(),
                result.coverages().stream().map(coverage -> CoverageView.of(coverage, currency)).toList(),
                new Amount(result.total().toPlainString(), currency));
    }

    record Amount(String amount, String currency) {}

    record CoverageView(String coverage, Amount premium, List<Step> trace) {

        static CoverageView of(CoveragePremium premium, String currency) {
            return new CoverageView(
                    premium.coverage(),
                    new Amount(premium.premium().toPlainString(), currency),
                    premium.trace().stream().map(Step::of).toList());
        }
    }

    record Step(
            int index,
            String type,
            @JsonInclude(JsonInclude.Include.NON_NULL) String table,
            String into,
            String value,
            List<Integer> rows,
            List<String> factors) {

        static Step of(TraceStep step) {
            return new Step(
                    step.index(),
                    step.type().name(),
                    step.table(),
                    step.into(),
                    plain(step.value()),
                    step.rows(),
                    step.factors());
        }

        private static String plain(BigDecimal value) {
            return value.stripTrailingZeros().toPlainString();
        }
    }
}
