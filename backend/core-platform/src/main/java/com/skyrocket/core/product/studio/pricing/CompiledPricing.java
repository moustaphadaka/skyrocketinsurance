package com.skyrocket.core.product.studio.pricing;

import com.skyrocket.core.product.studio.checks.Finding;
import com.skyrocket.core.product.studio.definition.InstalmentPlan;
import com.skyrocket.core.product.studio.definition.PricingModel;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Modèle tarifaire compilé : tables et étapes par garantie, prêtes à l'exécution, variable de durée
 * ({@code termVariable}, null : contrat annuel), fractionnements autorisés ({@code instalments}, null :
 * paiement unique), règles de souscription compilées et constats de compilation. Le modèle n'est exécutable que
 * sans constat.
 */
public record CompiledPricing(
        PricingModel model,
        Map<String, CompiledTable> tables,
        Map<String, List<CompiledStep>> steps,
        String termVariable,
        InstalmentPlan instalments,
        List<CompiledRule> rules,
        List<Finding> findings) {

    public CompiledPricing {
        tables = Collections.unmodifiableMap(new LinkedHashMap<>(tables));
        steps = Collections.unmodifiableMap(new LinkedHashMap<>(steps));
        rules = rules == null ? List.of() : List.copyOf(rules);
        findings = List.copyOf(findings);
    }

    /** Modèle compilé sans règle de souscription. */
    public CompiledPricing(
            PricingModel model,
            Map<String, CompiledTable> tables,
            Map<String, List<CompiledStep>> steps,
            String termVariable,
            InstalmentPlan instalments,
            List<Finding> findings) {
        this(model, tables, steps, termVariable, instalments, List.of(), findings);
    }

    public boolean executable() {
        return findings.isEmpty();
    }
}
