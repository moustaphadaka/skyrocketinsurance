package com.skyrocket.core.product.studio.pricing;

import com.skyrocket.core.product.studio.checks.Finding;
import java.util.List;

/** Résultat d'un test de propriété : réussi s'il n'a aucun constat (description fausse ou sens non respecté). */
public record PropertyOutcome(String code, boolean passed, List<Finding> findings) {

    public PropertyOutcome {
        findings = List.copyOf(findings);
    }
}
