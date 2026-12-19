package com.skyrocket.core.product.studio.checks;

import com.skyrocket.core.product.LocalizedText;
import com.skyrocket.core.product.studio.definition.Coverage;
import com.skyrocket.core.product.studio.definition.CoverageNature;
import com.skyrocket.core.product.studio.definition.Deductible;
import com.skyrocket.core.product.studio.definition.DeductibleType;
import com.skyrocket.core.product.studio.definition.Inclusion;
import com.skyrocket.core.product.studio.definition.Limit;
import com.skyrocket.core.product.studio.definition.LimitType;
import com.skyrocket.core.product.studio.definition.Plan;
import com.skyrocket.core.product.studio.definition.ProductDefinition;
import com.skyrocket.kernel.error.LocalizedMessage;
import com.skyrocket.kernel.money.Money;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Contrôles automatiques d'une version de produit (§4.5), toujours rendus dans le même ordre :
 * {@code STRUCTURE} (n°1), {@code COVERAGE_ATTRIBUTES} (n°2, en partie), {@code MOTOR_LIABILITY} (n°3),
 * {@code AMOUNTS} et {@code TRANSLATIONS} (n°12), {@code PRICING} (modèle tarifaire complet et compilable) et
 * {@code TESTS} (n°10 : jeux de tests au vert et couvrants). Une version ne se soumet que si tous réussissent.
 */
public final class ProductChecks {

    static final Set<String> MOTOR_LINES = Set.of("AUTOMOBILE", "DEUX_TROIS_ROUES");
    private static final BigDecimal HUNDRED = BigDecimal.valueOf(100);

    private ProductChecks() {}

    /**
     * Les sept contrôles. {@code pricing} et {@code tests} sont les constats déjà établis par la compilation du
     * modèle tarifaire et par ses jeux de tests (paquet {@code pricing}, qui dépend de celui-ci).
     */
    public static List<CheckResult> run(
            ProductHeader header, ProductDefinition definition, List<Finding> pricing, List<Finding> tests) {
        return List.of(
                CheckResult.of("STRUCTURE", structure(definition)),
                CheckResult.of("COVERAGE_ATTRIBUTES", coverageAttributes(definition)),
                CheckResult.of("MOTOR_LIABILITY", motorLiability(header, definition)),
                CheckResult.of("AMOUNTS", amounts(header, definition)),
                CheckResult.of("TRANSLATIONS", translations(definition)),
                CheckResult.of("PRICING", pricing),
                CheckResult.of("TESTS", tests));
    }

    public static boolean allPassed(List<CheckResult> results) {
        return results.stream().allMatch(result -> result.status() == CheckStatus.PASSED);
    }

    private static Finding finding(String pointer, String fr, String en) {
        return new Finding(pointer, LocalizedMessage.of(fr, en));
    }

    /** Au moins une garantie et une formule, codes uniques, références existantes, aucune garantie orpheline. */
    static List<Finding> structure(ProductDefinition definition) {
        List<Finding> findings = new ArrayList<>();
        if (definition.coverages().isEmpty()) {
            findings.add(finding("/coverages", "Le produit doit avoir au moins une garantie.",
                    "The product must have at least one coverage."));
        }
        if (definition.plans().isEmpty()) {
            findings.add(finding("/plans", "Le produit doit avoir au moins une formule.",
                    "The product must have at least one plan."));
        }
        Set<String> coverageCodes = new HashSet<>();
        for (int i = 0; i < definition.coverages().size(); i++) {
            String code = definition.coverages().get(i).code();
            if (!coverageCodes.add(code)) {
                findings.add(finding("/coverages/" + i + "/code", "Le code de garantie " + code + " est en double.",
                        "Coverage code " + code + " is duplicated."));
            }
        }
        Set<String> planCodes = new HashSet<>();
        Set<String> used = new HashSet<>();
        for (int i = 0; i < definition.plans().size(); i++) {
            Plan plan = definition.plans().get(i);
            String at = "/plans/" + i;
            if (!planCodes.add(plan.code())) {
                findings.add(finding(at + "/code", "Le code de formule " + plan.code() + " est en double.",
                        "Plan code " + plan.code() + " is duplicated."));
            }
            if (plan.coverages().isEmpty()) {
                findings.add(finding(at + "/coverages", "La formule " + plan.code() + " ne contient aucune garantie.",
                        "Plan " + plan.code() + " contains no coverage."));
            }
            Set<String> inPlan = new HashSet<>();
            for (int j = 0; j < plan.coverages().size(); j++) {
                String code = plan.coverages().get(j).coverageCode();
                if (!coverageCodes.contains(code)) {
                    findings.add(finding(at + "/coverages/" + j + "/coverageCode",
                            "La formule " + plan.code() + " cite la garantie " + code + ", qui n'existe pas.",
                            "Plan " + plan.code() + " refers to coverage " + code + ", which does not exist."));
                } else if (!inPlan.add(code)) {
                    findings.add(finding(at + "/coverages/" + j,
                            "La formule " + plan.code() + " cite deux fois la garantie " + code + ".",
                            "Plan " + plan.code() + " lists coverage " + code + " twice."));
                }
                used.add(code);
            }
        }
        for (int i = 0; i < definition.coverages().size(); i++) {
            String code = definition.coverages().get(i).code();
            if (!used.contains(code)) {
                findings.add(finding("/coverages/" + i, "La garantie " + code + " ne figure dans aucune formule.",
                        "Coverage " + code + " is not part of any plan."));
            }
        }
        return findings;
    }

    /** Chaque garantie a sa catégorie fiscale et son code réglementaire. */
    static List<Finding> coverageAttributes(ProductDefinition definition) {
        List<Finding> findings = new ArrayList<>();
        for (int i = 0; i < definition.coverages().size(); i++) {
            Coverage coverage = definition.coverages().get(i);
            if (isBlank(coverage.taxCategory())) {
                findings.add(finding("/coverages/" + i + "/taxCategory",
                        "La catégorie fiscale de la garantie " + coverage.code() + " est à renseigner.",
                        "The tax category of coverage " + coverage.code() + " is missing."));
            }
            if (isBlank(coverage.regulatoryCode())) {
                findings.add(finding("/coverages/" + i + "/regulatoryCode",
                        "Le code réglementaire de la garantie " + coverage.code() + " est à renseigner.",
                        "The regulatory code of coverage " + coverage.code() + " is missing."));
            }
        }
        return findings;
    }

    /** Branches automobiles : responsabilité civile obligatoire, incluse dans chaque formule. */
    static List<Finding> motorLiability(ProductHeader header, ProductDefinition definition) {
        List<Finding> findings = new ArrayList<>();
        if (!MOTOR_LINES.contains(header.lineOfBusiness())) {
            return findings;
        }
        Set<String> liabilities = definition.coverages().stream()
                .filter(c -> c.nature() == CoverageNature.LIABILITY && c.mandatoryByLaw())
                .map(Coverage::code)
                .collect(Collectors.toSet());
        if (liabilities.isEmpty()) {
            findings.add(finding("/coverages",
                    "La branche " + header.lineOfBusiness() + " exige une garantie de responsabilité civile"
                            + " (nature LIABILITY) obligatoire par la loi.",
                    "Line " + header.lineOfBusiness() + " requires a third-party liability coverage (nature"
                            + " LIABILITY) mandatory by law."));
            return findings;
        }
        for (int i = 0; i < definition.plans().size(); i++) {
            Plan plan = definition.plans().get(i);
            boolean included = plan.coverages().stream()
                    .anyMatch(item -> item.inclusion() == Inclusion.INCLUDED && liabilities.contains(item.coverageCode()));
            if (!included) {
                findings.add(finding("/plans/" + i + "/coverages",
                        "La formule " + plan.code() + " doit inclure d'office (INCLUDED) la responsabilité civile"
                                + " obligatoire (" + String.join(", ", liabilities.stream().sorted().toList()) + ").",
                        "Plan " + plan.code() + " must include (INCLUDED) the compulsory third-party liability ("
                                + String.join(", ", liabilities.stream().sorted().toList()) + ")."));
            }
        }
        return findings;
    }

    /** Montants dans la devise du produit, sans décimale de trop, pourcentages dans ]0, 100], champs cohérents. */
    static List<Finding> amounts(ProductHeader header, ProductDefinition definition) {
        List<Finding> findings = new ArrayList<>();
        for (int i = 0; i < definition.coverages().size(); i++) {
            Coverage coverage = definition.coverages().get(i);
            for (int j = 0; j < coverage.limits().size(); j++) {
                Limit limit = coverage.limits().get(j);
                String at = "/coverages/" + i + "/limits/" + j;
                boolean wantsAmount = limit.type() == LimitType.FIXED;
                boolean wantsPercentage = limit.type() == LimitType.PERCENT_OF_SUM_INSURED;
                presence(findings, at + "/amount", limit.amount() != null, wantsAmount, "plafond", "limit", limit.type());
                money(findings, header, at + "/amount", limit.amount());
                presence(findings, at + "/percentage", limit.percentage() != null, wantsPercentage, "plafond",
                        "limit", limit.type());
                percentage(findings, at + "/percentage", limit.percentage());
            }
            for (int j = 0; j < coverage.deductibles().size(); j++) {
                Deductible deductible = coverage.deductibles().get(j);
                String at = "/coverages/" + i + "/deductibles/" + j;
                boolean fixed = deductible.type() == DeductibleType.FIXED;
                presence(findings, at + "/amount", deductible.amount() != null, fixed, "franchise", "deductible",
                        deductible.type());
                money(findings, header, at + "/amount", deductible.amount());
                presence(findings, at + "/percentage", deductible.percentage() != null, !fixed, "franchise",
                        "deductible", deductible.type());
                percentage(findings, at + "/percentage", deductible.percentage());
                money(findings, header, at + "/minimum", deductible.minimum());
                money(findings, header, at + "/maximum", deductible.maximum());
                if (deductible.minimum() != null
                        && deductible.maximum() != null
                        && deductible.minimum().currency() == deductible.maximum().currency()
                        && deductible.minimum().amount().compareTo(deductible.maximum().amount()) > 0) {
                    findings.add(finding(at + "/maximum", "Le maximum de la franchise est inférieur à son minimum.",
                            "The deductible maximum is lower than its minimum."));
                }
            }
        }
        return findings;
    }

    private static void presence(
            List<Finding> findings, String pointer, boolean present, boolean wanted, String fr, String en, Enum<?> type) {
        String field = pointer.substring(pointer.lastIndexOf('/') + 1);
        if (wanted && !present) {
            findings.add(finding(pointer, "Une " + fr + " de type " + type + " exige le champ " + field + ".",
                    "A " + en + " of type " + type + " requires field " + field + "."));
        } else if (!wanted && present) {
            findings.add(finding(pointer, "Une " + fr + " de type " + type + " n'a pas de champ " + field + ".",
                    "A " + en + " of type " + type + " has no field " + field + "."));
        }
    }

    private static void money(List<Finding> findings, ProductHeader header, String pointer, Money money) {
        if (money == null) {
            return;
        }
        if (money.currency() != header.currency()) {
            findings.add(finding(pointer + "/currency",
                    "Montant en " + money.currency() + " pour un produit en " + header.currency() + ".",
                    "Amount in " + money.currency() + " for a product in " + header.currency() + "."));
        }
        int decimals = money.currency().decimals();
        if (money.amount().scale() > decimals) {
            findings.add(finding(pointer + "/amount",
                    "Le montant " + money.amountAsString() + " a trop de décimales : " + money.currency() + " en admet "
                            + decimals + ".",
                    "Amount " + money.amountAsString() + " has too many decimals: " + money.currency() + " allows "
                            + decimals + "."));
        } else if (money.amount().signum() <= 0) {
            findings.add(finding(pointer + "/amount", "Le montant doit être strictement positif.",
                    "The amount must be greater than zero."));
        }
    }

    private static void percentage(List<Finding> findings, String pointer, BigDecimal percentage) {
        if (percentage != null && (percentage.signum() <= 0 || percentage.compareTo(HUNDRED) > 0)) {
            findings.add(finding(pointer, "Le pourcentage " + percentage.toPlainString() + " doit être dans ]0, 100].",
                    "Percentage " + percentage.toPlainString() + " must be in ]0, 100]."));
        }
    }

    /** Français et anglais renseignés : nom et description du produit, chaque garantie, chaque formule. */
    static List<Finding> translations(ProductDefinition definition) {
        List<Finding> findings = new ArrayList<>();
        text(findings, "", "name", "du produit", "of the product", definition.name());
        if (definition.description() != null) {
            text(findings, "", "description", "du produit", "of the product", definition.description());
        }
        for (int i = 0; i < definition.coverages().size(); i++) {
            Coverage coverage = definition.coverages().get(i);
            text(findings, "/coverages/" + i, "name", "de la garantie " + coverage.code(),
                    "of coverage " + coverage.code(), coverage.name());
        }
        for (int i = 0; i < definition.plans().size(); i++) {
            Plan plan = definition.plans().get(i);
            text(findings, "/plans/" + i, "name", "de la formule " + plan.code(), "of plan " + plan.code(),
                    plan.name());
        }
        return findings;
    }

    private static void text(
            List<Finding> findings, String pointer, String field, String fr, String en, LocalizedText text) {
        String what = "name".equals(field) ? "Nom" : "Description";
        String whatEn = "name".equals(field) ? "Name" : "Description";
        if (isBlank(text.fr())) {
            findings.add(finding(pointer + "/" + field + "/fr", what + " français manquant " + fr + ".",
                    "Missing French " + whatEn.toLowerCase() + " " + en + "."));
        }
        if (isBlank(text.en())) {
            findings.add(finding(pointer + "/" + field + "/en", what + " anglais manquant " + fr + ".",
                    "Missing English " + whatEn.toLowerCase() + " " + en + "."));
        }
    }

    private static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }
}
