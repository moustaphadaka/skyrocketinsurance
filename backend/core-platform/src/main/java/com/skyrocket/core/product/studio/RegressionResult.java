package com.skyrocket.core.product.studio;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.skyrocket.core.product.studio.ProductStudioService.RegressionRun;
import com.skyrocket.core.product.studio.TestResults.Amounts;
import com.skyrocket.core.product.studio.TestResults.FindingView;
import com.skyrocket.core.product.studio.checks.Finding;
import com.skyrocket.core.product.studio.pricing.RegressionReport;
import java.math.BigDecimal;
import java.util.List;

/**
 * Non-régression entre deux versions ({@code RegressionReport} du contrat) : montants en chaînes décimales, écarts
 * relatifs à 4 décimales (0.0889 pour + 8,89 %), messages dans la langue demandée.
 */
record RegressionResult(
        String version,
        String against,
        String date,
        @JsonInclude(JsonInclude.Include.NON_NULL) PackReference pack,
        Summary summary,
        List<CaseView> cases,
        List<FindingView> findings) {

    static RegressionResult of(RegressionRun run, String language) {
        RegressionReport report = run.report();
        RegressionReport.Summary summary = report.summary();
        return new RegressionResult(
                run.version().row().number(),
                run.against().row().number(),
                run.date().toString(),
                PackReference.of(run.pack()),
                new Summary(
                        summary.cases(),
                        summary.unchanged(),
                        summary.increased(),
                        summary.decreased(),
                        summary.changed(),
                        summary.notComparable(),
                        plain(summary.largestIncrease()),
                        plain(summary.largestDecrease())),
                report.cases().stream().map(c -> CaseView.of(c, language)).toList(),
                views(report.findings(), language));
    }

    private static String plain(BigDecimal amount) {
        return amount == null ? null : amount.toPlainString();
    }

    private static List<FindingView> views(List<Finding> findings, String language) {
        return findings.stream().map(finding -> new FindingView(finding.pointer(), finding.message().in(language))).toList();
    }

    /** Répartition des écarts entre les deux versions. */
    record Summary(
            int cases,
            int unchanged,
            int increased,
            int decreased,
            int changed,
            int notComparable,
            @JsonInclude(JsonInclude.Include.NON_NULL) String largestIncrease,
            @JsonInclude(JsonInclude.Include.NON_NULL) String largestDecrease) {}

    /** Écart de prime nette, relatif (absent si la prime de référence est nulle) et TTC (si les deux la portent). */
    record Gap(
            String total,
            @JsonInclude(JsonInclude.Include.NON_NULL) String rate,
            @JsonInclude(JsonInclude.Include.NON_NULL) String invoiceTotal) {}

    record CaseView(
            String code,
            @JsonInclude(JsonInclude.Include.NON_NULL) String label,
            String source,
            String status,
            @JsonInclude(JsonInclude.Include.NON_NULL) Amounts version,
            @JsonInclude(JsonInclude.Include.NON_NULL) Amounts against,
            @JsonInclude(JsonInclude.Include.NON_NULL) Gap gap,
            List<FindingView> findings) {

        static CaseView of(RegressionReport.Case c, String language) {
            return new CaseView(
                    c.code(),
                    c.label() == null ? null : c.label().in(language),
                    c.source().name(),
                    c.status().name(),
                    amounts(c.version()),
                    amounts(c.against()),
                    c.totalGap() == null
                            ? null
                            : new Gap(c.totalGap().toPlainString(), plain(c.totalRate()), plain(c.invoiceGap())),
                    views(c.findings(), language));
        }

        private static Amounts amounts(RegressionReport.Amounts amounts) {
            return amounts == null ? null : Amounts.of(amounts.coverages(), amounts.total(), amounts.invoiceTotal());
        }
    }
}
