package com.skyrocket.core.product.studio.checks;

import java.util.List;

/** Résultat d'un contrôle : réussi sans constat, en échec avec au moins un constat. */
public record CheckResult(String code, CheckStatus status, List<Finding> findings) {

    public CheckResult {
        findings = List.copyOf(findings);
    }

    static CheckResult of(String code, List<Finding> findings) {
        return new CheckResult(code, findings.isEmpty() ? CheckStatus.PASSED : CheckStatus.FAILED, findings);
    }
}
