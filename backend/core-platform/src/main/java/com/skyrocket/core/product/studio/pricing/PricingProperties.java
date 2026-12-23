package com.skyrocket.core.product.studio.pricing;

import com.skyrocket.core.product.studio.checks.Finding;
import com.skyrocket.core.product.studio.definition.PricingProperty;
import com.skyrocket.core.product.studio.definition.PricingTest;
import com.skyrocket.core.product.studio.definition.PricingVariable;
import com.skyrocket.core.product.studio.definition.ProductDefinition;
import com.skyrocket.core.product.studio.definition.PropertyDirection;
import com.skyrocket.core.product.studio.definition.VariableType;
import com.skyrocket.kernel.error.BusinessException;
import com.skyrocket.kernel.error.LocalizedMessage;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.JsonNodeFactory;

/**
 * Tests de propriétés (§4.3) : chaque propriété tarifie son jeu de test pour chacune de ses valeurs et vérifie
 * que la prime cible évolue dans le sens attendu. Une description fausse (jeu de test ou variable inconnus,
 * valeurs mal ordonnées, cible inconnue) est un constat de la propriété, comme l'écart d'un jeu de test : elle
 * fait échouer le contrôle {@code TESTS} sans empêcher de tarifer.
 */
final class PricingProperties {

    private PricingProperties() {}

    static List<PropertyOutcome> run(CompiledPricing compiled, ProductDefinition definition, PricingContext context) {
        Map<String, PricingTest> tests = new LinkedHashMap<>();
        compiled.model().tests().forEach(test -> tests.putIfAbsent(test.code(), test));
        Set<String> coverages = new HashSet<>();
        definition.coverages().forEach(coverage -> coverages.add(coverage.code()));
        Set<String> codes = new HashSet<>();
        List<PropertyOutcome> outcomes = new ArrayList<>();
        List<PricingProperty> properties = compiled.model().properties();
        for (int i = 0; i < properties.size(); i++) {
            PricingProperty property = properties.get(i);
            String at = "/pricing/properties/" + i;
            List<Finding> findings = described(compiled, property, at, tests, coverages, codes);
            if (findings.isEmpty()) {
                findings = evaluated(compiled, definition, context, property, tests.get(property.test()), at);
            }
            outcomes.add(new PropertyOutcome(property.code(), findings.isEmpty(), findings));
        }
        return outcomes;
    }

    /** Constats de description : code unique, jeu de test, variable numérique, valeurs croissantes, cible. */
    private static List<Finding> described(
            CompiledPricing compiled,
            PricingProperty property,
            String at,
            Map<String, PricingTest> tests,
            Set<String> coverages,
            Set<String> codes) {
        List<Finding> findings = new ArrayList<>();
        if (!codes.add(property.code())) {
            findings.add(finding(at + "/code", "Propriété en double : " + property.code() + ".",
                    "Duplicate property: " + property.code() + "."));
        }
        if (!tests.containsKey(property.test())) {
            findings.add(finding(at + "/test",
                    "Jeu de test inconnu : " + property.test() + " ; une propriété part d'un jeu de test du modèle.",
                    "Unknown test case: " + property.test() + "; a property starts from a test case of the model."));
        }
        PricingVariable variable = compiled.model().variables().stream()
                .filter(candidate -> candidate.code().equals(property.variable()))
                .findFirst()
                .orElse(null);
        if (variable == null || variable.type() != VariableType.NUMBER) {
            findings.add(finding(at + "/variable",
                    "Une propriété fait varier une variable numérique du modèle : " + property.variable() + ".",
                    "A property varies a number variable of the model: " + property.variable() + "."));
        }
        List<BigDecimal> values = property.values();
        if (values.size() < 2) {
            findings.add(finding(at + "/values", "Deux valeurs au moins.", "Two values at least."));
        } else {
            for (int v = 1; v < values.size(); v++) {
                if (values.get(v).compareTo(values.get(v - 1)) <= 0) {
                    findings.add(finding(at + "/values",
                            "Les valeurs doivent être dans l'ordre strictement croissant.",
                            "The values must be in strictly increasing order."));
                    break;
                }
            }
        }
        if (!PricingProperty.TOTAL.equals(property.target()) && !coverages.contains(property.target())) {
            findings.add(finding(at + "/target",
                    "Cible inconnue : " + property.target() + " ; TOTAL ou une garantie du produit.",
                    "Unknown target: " + property.target() + "; TOTAL or a coverage of the product."));
        }
        return findings;
    }

    /** Tarifie le jeu de test pour chaque valeur et compare chaque paire de primes consécutives. */
    private static List<Finding> evaluated(
            CompiledPricing compiled,
            ProductDefinition definition,
            PricingContext context,
            PricingProperty property,
            PricingTest test,
            String at) {
        List<Finding> findings = new ArrayList<>();
        String name = property.variable();
        String target = property.target();
        BigDecimal previous = null;
        BigDecimal previousValue = null;
        for (BigDecimal value : property.values()) {
            Map<String, JsonNode> inputs = new LinkedHashMap<>(test.inputs());
            inputs.put(name, JsonNodeFactory.instance.numberNode(value));
            PricingResult result;
            try {
                result = PricingEngine.price(
                        compiled, definition, context, new PricingRequest(test.plan(), test.options(), inputs));
            } catch (BusinessException refused) {
                LocalizedMessage reason = refused.violations().isEmpty()
                        ? refused.detail()
                        : refused.violations().getFirst().message();
                findings.add(impossible(property, at, value, reason));
                return findings;
            } catch (PricingFailure failure) {
                findings.add(impossible(property, at, value, failure.message()));
                return findings;
            }
            BigDecimal premium = premium(result, target);
            if (premium == null) {
                findings.add(finding(at,
                        "Propriété " + property.code() + " : la garantie " + target + " n'est pas tarifée dans la"
                                + " formule " + test.plan() + " du jeu de test " + test.code() + ".",
                        "Property " + property.code() + ": coverage " + target + " is not priced in plan "
                                + test.plan() + " of test case " + test.code() + "."));
                return findings;
            }
            if (previous != null && broken(property.direction(), previous, premium)) {
                boolean rising = property.direction() == PropertyDirection.NON_DECREASING;
                findings.add(finding(at,
                        "Propriété " + property.code() + " : prime de " + target + " " + plain(previous) + " pour "
                                + name + " = " + plain(previousValue) + ", puis " + plain(premium) + " pour "
                                + plain(value) + " (elle ne devait pas " + (rising ? "diminuer" : "augmenter") + ").",
                        "Property " + property.code() + ": premium of " + target + " " + plain(previous) + " for "
                                + name + " = " + plain(previousValue) + ", then " + plain(premium) + " for "
                                + plain(value) + " (it must not " + (rising ? "decrease" : "increase") + ")."));
            }
            previous = premium;
            previousValue = value;
        }
        return findings;
    }

    private static BigDecimal premium(PricingResult result, String target) {
        if (PricingProperty.TOTAL.equals(target)) {
            return result.total();
        }
        return result.coverages().stream()
                .filter(premium -> premium.coverage().equals(target))
                .map(CoveragePremium::premium)
                .findFirst()
                .orElse(null);
    }

    private static boolean broken(PropertyDirection direction, BigDecimal previous, BigDecimal current) {
        int comparison = current.compareTo(previous);
        return direction == PropertyDirection.NON_DECREASING ? comparison < 0 : comparison > 0;
    }

    private static Finding impossible(PricingProperty property, String at, BigDecimal value, LocalizedMessage reason) {
        return finding(at,
                "Propriété " + property.code() + " : tarification impossible pour " + property.variable() + " = "
                        + plain(value) + " : " + reason.in("fr"),
                "Property " + property.code() + ": pricing failed for " + property.variable() + " = "
                        + plain(value) + ": " + reason.in("en"));
    }

    private static String plain(BigDecimal value) {
        BigDecimal stripped = value.stripTrailingZeros();
        return (stripped.scale() < 0 ? stripped.setScale(0) : stripped).toPlainString();
    }

    private static Finding finding(String pointer, String fr, String en) {
        return new Finding(pointer, LocalizedMessage.of(fr, en));
    }
}
