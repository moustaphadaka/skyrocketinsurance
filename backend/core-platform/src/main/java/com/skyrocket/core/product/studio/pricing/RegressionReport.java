package com.skyrocket.core.product.studio.pricing;

import com.skyrocket.core.product.LocalizedText;
import com.skyrocket.core.product.studio.checks.Finding;
import java.math.BigDecimal;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Non-régression entre deux versions d'un produit (§4.3) : chaque jeu de test de l'une ou de l'autre, tarifé sur
 * les deux modèles, et l'écart de prime nette et TTC ; {@code findings} porte les constats généraux (modèle non
 * exécutable).
 */
public record RegressionReport(List<Case> cases, List<Finding> findings) {

    public RegressionReport {
        cases = List.copyOf(cases);
        findings = List.copyOf(findings);
    }

    /** Version qui porte le jeu de test : les deux, la version comparée seule, ou la version de référence seule. */
    public enum Source {
        BOTH,
        VERSION,
        AGAINST
    }

    /** Effet de la nouvelle version sur le cas, d'après la prime nette, puis le détail par garantie et la TTC. */
    public enum Status {
        UNCHANGED,
        INCREASED,
        DECREASED,
        CHANGED,
        NOT_COMPARABLE
    }

    /** Primes obtenues pour un cas sur un modèle : par garantie, total net, et TTC (nulle sans quittance). */
    public record Amounts(Map<String, BigDecimal> coverages, BigDecimal total, BigDecimal invoiceTotal) {

        public Amounts {
            coverages = Collections.unmodifiableMap(new LinkedHashMap<>(coverages));
        }
    }

    /**
     * Un cas comparé : primes sur chaque modèle (nulles si le cas n'y est pas tarifable), écart net
     * ({@code version − against}), écart relatif (au total de référence, nul si celui-ci est nul) et écart TTC.
     */
    public record Case(
            String code,
            LocalizedText label,
            Source source,
            Status status,
            Amounts version,
            Amounts against,
            BigDecimal totalGap,
            BigDecimal totalRate,
            BigDecimal invoiceGap,
            List<Finding> findings) {

        public Case {
            findings = List.copyOf(findings);
        }
    }

    /** Répartition des écarts : nombre de cas par statut, plus forte hausse et plus forte baisse relatives. */
    public record Summary(
            int cases,
            int unchanged,
            int increased,
            int decreased,
            int changed,
            int notComparable,
            BigDecimal largestIncrease,
            BigDecimal largestDecrease) {}

    public Summary summary() {
        BigDecimal largestIncrease = null;
        BigDecimal largestDecrease = null;
        int[] counts = new int[Status.values().length];
        for (Case c : cases) {
            counts[c.status().ordinal()]++;
            BigDecimal rate = c.totalRate();
            if (rate == null) {
                continue;
            }
            if (rate.signum() > 0 && (largestIncrease == null || rate.compareTo(largestIncrease) > 0)) {
                largestIncrease = rate;
            }
            if (rate.signum() < 0 && (largestDecrease == null || rate.compareTo(largestDecrease) < 0)) {
                largestDecrease = rate;
            }
        }
        return new Summary(
                cases.size(),
                counts[Status.UNCHANGED.ordinal()],
                counts[Status.INCREASED.ordinal()],
                counts[Status.DECREASED.ordinal()],
                counts[Status.CHANGED.ordinal()],
                counts[Status.NOT_COMPARABLE.ordinal()],
                largestIncrease,
                largestDecrease);
    }

    /** Vrai si les deux montants sont égaux en valeur (100 et 100.00), ou tous deux absents. */
    static boolean same(BigDecimal left, BigDecimal right) {
        if (left == null || right == null) {
            return Objects.equals(left, right);
        }
        return left.compareTo(right) == 0;
    }
}
