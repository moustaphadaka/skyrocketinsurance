package com.skyrocket.core.product.studio.pricing;

import com.skyrocket.core.product.studio.checks.Finding;
import com.skyrocket.core.product.studio.definition.CoveragePricing;
import com.skyrocket.core.product.studio.definition.DecisionTable;
import com.skyrocket.core.product.studio.definition.PricingModel;
import com.skyrocket.core.product.studio.definition.PricingStep;
import com.skyrocket.core.product.studio.definition.PricingTest;
import com.skyrocket.core.product.studio.definition.ProductDefinition;
import com.skyrocket.core.product.studio.definition.StepType;
import com.skyrocket.kernel.error.BusinessException;
import com.skyrocket.kernel.error.FieldViolation;
import com.skyrocket.kernel.error.LocalizedMessage;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Joue les jeux de tests d'un modèle tarifaire (§4.3) : compare primes obtenues et attendues, garantie par
 * garantie et au total, à la tolérance près ; mesure la couverture des lignes de table et des facteurs.
 */
public final class PricingTests {

    private PricingTests() {}

    public static TestReport run(CompiledPricing compiled, ProductDefinition definition, PricingContext context) {
        if (!compiled.executable()) {
            return TestReport.notRunnable();
        }
        PricingModel model = compiled.model();
        Map<String, Set<Integer>> rowsHit = new HashMap<>();
        Set<String> factorsApplied = new HashSet<>();
        List<TestOutcome> outcomes = new ArrayList<>();
        for (int i = 0; i < model.tests().size(); i++) {
            outcomes.add(run(compiled, definition, context, model.tests().get(i), "/pricing/tests/" + i, rowsHit,
                    factorsApplied));
        }
        return new TestReport(true, outcomes, uncovered(model, rowsHit, factorsApplied),
                PricingProperties.run(compiled, definition, context));
    }

    private static TestOutcome run(
            CompiledPricing compiled,
            ProductDefinition definition,
            PricingContext context,
            PricingTest test,
            String at,
            Map<String, Set<Integer>> rowsHit,
            Set<String> factorsApplied) {
        PricingResult result;
        try {
            result = PricingEngine.price(
                    compiled, definition, context, new PricingRequest(test.plan(), test.options(), test.inputs()));
        } catch (BusinessException invalid) {
            List<Finding> findings = new ArrayList<>();
            for (FieldViolation violation : invalid.violations()) {
                findings.add(new Finding(at + violation.pointer(), violation.message()));
            }
            return new TestOutcome(test.code(), false, Map.of(), null, null, findings);
        } catch (PricingFailure failure) {
            return new TestOutcome(test.code(), false, Map.of(), null, null, List.of(new Finding(
                    failure.pointer(),
                    LocalizedMessage.of(
                            "Test " + test.code() + " : " + failure.message().in("fr"),
                            "Test " + test.code() + ": " + failure.message().in("en")))));
        }
        Map<String, BigDecimal> actual = new LinkedHashMap<>();
        for (CoveragePremium premium : result.coverages()) {
            actual.put(premium.coverage(), premium.premium());
            for (TraceStep step : premium.trace()) {
                if (step.table() != null && step.source() == null) {
                    rowsHit.computeIfAbsent(step.table(), table -> new HashSet<>()).addAll(step.rows());
                }
                for (String factor : step.factors()) {
                    factorsApplied.add(premium.coverage() + "/" + step.index() + "/" + factor);
                }
            }
        }
        List<Finding> findings = new ArrayList<>();
        Set<String> compared = new LinkedHashSet<>(test.expectedCoverages().keySet());
        compared.addAll(actual.keySet());
        for (String coverage : compared) {
            compare(test, at, coverage, test.expectedCoverages().get(coverage), actual.get(coverage), findings);
        }
        compare(test, at, null, test.expectedTotal(), result.total(), findings);
        BigDecimal invoiceTotal = result.invoice() == null ? null : result.invoice().total();
        if (test.expectedInvoiceTotal() != null) {
            if (invoiceTotal == null) {
                findings.add(new Finding(at + "/expected/invoiceTotal", noInvoice(test, context)));
            } else {
                compare(test, at, "TTC", test.expectedInvoiceTotal(), invoiceTotal, findings);
            }
        }
        return new TestOutcome(test.code(), findings.isEmpty(), actual, result.total(), invoiceTotal, findings);
    }

    /** Pourquoi la prime TTC attendue ne peut pas être comparée : pas de pack, ou pack dans une autre devise. */
    private static LocalizedMessage noInvoice(PricingTest test, PricingContext context) {
        if (context.pack() == null) {
            return LocalizedMessage.of(
                    "Test " + test.code() + " : prime TTC attendue, mais aucun pack juridictionnel "
                            + context.jurisdiction() + " n'est en vigueur au " + context.date() + ".",
                    "Test " + test.code() + ": an all-taxes premium is expected, but no " + context.jurisdiction()
                            + " jurisdiction pack is in force on " + context.date() + ".");
        }
        return LocalizedMessage.of(
                "Test " + test.code() + " : prime TTC attendue, mais le pack " + context.pack().id() + " est en "
                        + context.pack().currency() + " et le produit en " + context.currency() + ".",
                "Test " + test.code() + ": an all-taxes premium is expected, but the " + context.pack().id()
                        + " pack is in " + context.pack().currency() + " and the product in " + context.currency()
                        + ".");
    }

    /** Compare une prime (garantie, ou total si {@code coverage} est null) ; ajoute un constat en cas d'écart. */
    private static void compare(
            PricingTest test,
            String at,
            String coverage,
            BigDecimal expected,
            BigDecimal actual,
            List<Finding> findings) {
        String what = coverage == null ? "total" : coverage;
        if (expected == null) {
            findings.add(new Finding(at, LocalizedMessage.of(
                    "Test " + test.code() + " : la prime de " + what + " (" + actual.toPlainString()
                            + ") n'a pas de valeur attendue.",
                    "Test " + test.code() + ": the premium of " + what + " (" + actual.toPlainString()
                            + ") has no expected value.")));
            return;
        }
        if (actual == null) {
            findings.add(new Finding(at, LocalizedMessage.of(
                    "Test " + test.code() + " : " + what + " est attendue mais n'est pas tarifée dans cette formule.",
                    "Test " + test.code() + ": " + what + " is expected but not priced in this plan.")));
            return;
        }
        BigDecimal gap = actual.subtract(expected).abs();
        if (gap.compareTo(test.tolerance()) > 0) {
            findings.add(new Finding(at, LocalizedMessage.of(
                    "Test " + test.code() + " : " + what + " attendue " + expected.toPlainString() + ", obtenue "
                            + actual.toPlainString() + " (écart " + gap.toPlainString() + ", tolérance "
                            + test.tolerance().toPlainString() + ").",
                    "Test " + test.code() + ": " + what + " expected " + expected.toPlainString() + ", got "
                            + actual.toPlainString() + " (gap " + gap.toPlainString() + ", tolerance "
                            + test.tolerance().toPlainString() + ").")));
        }
    }

    private static List<Finding> uncovered(
            PricingModel model, Map<String, Set<Integer>> rowsHit, Set<String> factorsApplied) {
        List<Finding> uncovered = new ArrayList<>();
        for (int t = 0; t < model.tables().size(); t++) {
            DecisionTable table = model.tables().get(t);
            Set<Integer> hit = rowsHit.getOrDefault(table.code(), Set.of());
            for (int r = 0; r < table.rows().size(); r++) {
                if (!hit.contains(r)) {
                    uncovered.add(new Finding("/pricing/tables/" + t + "/rows/" + r, LocalizedMessage.of(
                            "Table " + table.code() + ", ligne " + (r + 1) + " : aucun test ne l'atteint.",
                            "Table " + table.code() + ", row " + (r + 1) + ": no test reaches it.")));
                }
            }
        }
        for (int c = 0; c < model.coverages().size(); c++) {
            CoveragePricing coverage = model.coverages().get(c);
            for (int s = 0; s < coverage.steps().size(); s++) {
                PricingStep step = coverage.steps().get(s);
                if (step.type() != StepType.COEFFICIENTS) {
                    continue;
                }
                for (int f = 0; f < step.factors().size(); f++) {
                    String code = step.factors().get(f).code();
                    if (!factorsApplied.contains(coverage.coverage() + "/" + s + "/" + code)) {
                        uncovered.add(new Finding(
                                "/pricing/coverages/" + c + "/steps/" + s + "/factors/" + f,
                                LocalizedMessage.of(
                                        coverage.coverage() + ", facteur " + code + " : aucun test ne l'applique.",
                                        coverage.coverage() + ", factor " + code + ": no test applies it.")));
                    }
                }
            }
        }
        return uncovered;
    }
}
