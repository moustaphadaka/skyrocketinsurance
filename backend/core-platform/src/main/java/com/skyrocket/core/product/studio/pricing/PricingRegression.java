package com.skyrocket.core.product.studio.pricing;

import com.skyrocket.core.product.studio.checks.Finding;
import com.skyrocket.core.product.studio.definition.PricingTest;
import com.skyrocket.core.product.studio.definition.ProductDefinition;
import com.skyrocket.core.product.studio.pricing.RegressionReport.Amounts;
import com.skyrocket.core.product.studio.pricing.RegressionReport.Case;
import com.skyrocket.core.product.studio.pricing.RegressionReport.Source;
import com.skyrocket.core.product.studio.pricing.RegressionReport.Status;
import com.skyrocket.kernel.error.BusinessException;
import com.skyrocket.kernel.error.FieldViolation;
import com.skyrocket.kernel.error.LocalizedMessage;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Non-régression entre deux versions d'un produit (§4.3) : l'union des jeux de tests des deux versions, par code
 * (ceux de la version comparée d'abord, dans leur ordre, puis ceux que seule la version de référence porte), est
 * tarifée sur chacun des deux modèles. Un code présent des deux côtés se joue avec les entrées de la version
 * comparée. Les montants sont comparés exactement, sans tolérance.
 */
public final class PricingRegression {

    /** Échelle des écarts relatifs : 4 décimales (0,0889 pour + 8,89 %). */
    static final int RATE_SCALE = 4;

    private PricingRegression() {}

    /** Un côté de la comparaison : numéro de version, modèle compilé, définition (nulle si illisible), contexte. */
    public record Side(String number, CompiledPricing compiled, ProductDefinition definition, PricingContext context) {

        boolean executable() {
            return definition != null && definition.pricing() != null && compiled.executable();
        }

        List<PricingTest> tests() {
            return definition == null || definition.pricing() == null ? List.of() : definition.pricing().tests();
        }
    }

    /** Résultat d'un cas sur un côté : les primes, ou le constat qui empêche de le tarifer. */
    private record Priced(Amounts amounts, Finding finding) {}

    public static RegressionReport compare(Side version, Side against) {
        List<Finding> general = new ArrayList<>();
        for (Side side : List.of(version, against)) {
            if (!side.executable()) {
                general.add(new Finding("/pricing", LocalizedMessage.of(
                        "La version " + side.number() + " n'a pas de modèle tarifaire exécutable.",
                        "Version " + side.number() + " has no executable pricing model.")));
            }
        }
        Map<String, Integer> versionTests = indexes(version.tests());
        Map<String, Integer> againstTests = indexes(against.tests());
        List<Case> cases = new ArrayList<>();
        for (int i = 0; i < version.tests().size(); i++) {
            PricingTest test = version.tests().get(i);
            if (versionTests.get(test.code()) != i) {
                continue;
            }
            Source source = againstTests.containsKey(test.code()) ? Source.BOTH : Source.VERSION;
            cases.add(compare(test, "/pricing/tests/" + i, source, version, against));
        }
        for (int i = 0; i < against.tests().size(); i++) {
            PricingTest test = against.tests().get(i);
            if (!versionTests.containsKey(test.code()) && againstTests.get(test.code()) == i) {
                cases.add(compare(test, "/pricing/tests/" + i, Source.AGAINST, version, against));
            }
        }
        return new RegressionReport(cases, general);
    }

    /** Position de la première occurrence de chaque code. */
    private static Map<String, Integer> indexes(List<PricingTest> tests) {
        Map<String, Integer> indexes = new LinkedHashMap<>();
        for (int i = 0; i < tests.size(); i++) {
            indexes.putIfAbsent(tests.get(i).code(), i);
        }
        return indexes;
    }

    private static Case compare(PricingTest test, String pointer, Source source, Side version, Side against) {
        Priced left = price(test, pointer, version);
        Priced right = price(test, pointer, against);
        List<Finding> findings = new ArrayList<>();
        if (left.finding() != null) {
            findings.add(left.finding());
        }
        if (right.finding() != null) {
            findings.add(right.finding());
        }
        if (left.amounts() == null || right.amounts() == null) {
            return new Case(test.code(), test.label(), source, Status.NOT_COMPARABLE, left.amounts(), right.amounts(),
                    null, null, null, findings);
        }
        BigDecimal gap = left.amounts().total().subtract(right.amounts().total());
        BigDecimal invoiceGap = left.amounts().invoiceTotal() == null || right.amounts().invoiceTotal() == null
                ? null
                : left.amounts().invoiceTotal().subtract(right.amounts().invoiceTotal());
        return new Case(test.code(), test.label(), source, status(left.amounts(), right.amounts()), left.amounts(),
                right.amounts(), gap, rate(gap, right.amounts().total()), invoiceGap, findings);
    }

    /** Tarifie le cas sur un côté ; un modèle non exécutable ne donne ni primes ni constat propre au cas. */
    private static Priced price(PricingTest test, String pointer, Side side) {
        if (!side.executable()) {
            return new Priced(null, null);
        }
        try {
            PricingResult result = PricingEngine.price(side.compiled(), side.definition(), side.context(),
                    new PricingRequest(test.plan(), test.options(), test.inputs()));
            Map<String, BigDecimal> coverages = new LinkedHashMap<>();
            for (CoveragePremium premium : result.coverages()) {
                coverages.put(premium.coverage(), premium.premium());
            }
            BigDecimal invoiceTotal = result.invoice() == null ? null : result.invoice().total();
            return new Priced(new Amounts(coverages, result.total(), invoiceTotal), null);
        } catch (BusinessException invalid) {
            FieldViolation first = invalid.violations().isEmpty() ? null : invalid.violations().getFirst();
            LocalizedMessage reason = first == null ? invalid.detail() : first.message();
            String at = first == null ? pointer : pointer + first.pointer();
            return new Priced(null, finding(side, at, reason));
        } catch (PricingFailure failure) {
            return new Priced(null, finding(side, failure.pointer(), failure.message()));
        }
    }

    private static Finding finding(Side side, String pointer, LocalizedMessage reason) {
        return new Finding(pointer, LocalizedMessage.of(
                "Version " + side.number() + " : " + reason.in("fr"),
                "Version " + side.number() + ": " + reason.in("en")));
    }

    /** Statut d'un cas tarifé des deux côtés : d'après le total net, puis les garanties et la TTC. */
    static Status status(Amounts version, Amounts against) {
        int total = version.total().compareTo(against.total());
        if (total > 0) {
            return Status.INCREASED;
        }
        if (total < 0) {
            return Status.DECREASED;
        }
        if (!RegressionReport.same(version.invoiceTotal(), against.invoiceTotal())) {
            return Status.CHANGED;
        }
        Set<String> coverages = new HashSet<>(version.coverages().keySet());
        coverages.addAll(against.coverages().keySet());
        for (String coverage : coverages) {
            if (!RegressionReport.same(version.coverages().get(coverage), against.coverages().get(coverage))) {
                return Status.CHANGED;
            }
        }
        return Status.UNCHANGED;
    }

    /** Écart relatif au total de référence, à 4 décimales ; nul si le total de référence est nul. */
    static BigDecimal rate(BigDecimal gap, BigDecimal reference) {
        if (reference.signum() == 0) {
            return null;
        }
        return gap.divide(reference, RATE_SCALE, RoundingMode.HALF_EVEN);
    }
}
