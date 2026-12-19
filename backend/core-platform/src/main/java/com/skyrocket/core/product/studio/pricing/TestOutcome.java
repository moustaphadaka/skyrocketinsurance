package com.skyrocket.core.product.studio.pricing;

import com.skyrocket.core.product.studio.checks.Finding;
import java.math.BigDecimal;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Résultat d'un jeu de test : primes obtenues (vides si le calcul a échoué), prime TTC obtenue (nulle sans
 * quittance) et constats.
 */
public record TestOutcome(
        String code,
        boolean passed,
        Map<String, BigDecimal> actualCoverages,
        BigDecimal actualTotal,
        BigDecimal actualInvoiceTotal,
        List<Finding> findings) {

    public TestOutcome {
        actualCoverages = Collections.unmodifiableMap(new LinkedHashMap<>(actualCoverages));
        findings = List.copyOf(findings);
    }
}
