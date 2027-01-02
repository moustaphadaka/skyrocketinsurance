package com.skyrocket.core.product.studio.checks;

import com.skyrocket.core.product.LocalizedText;
import com.skyrocket.core.product.studio.definition.Coverage;
import com.skyrocket.core.product.studio.definition.CoverageNature;
import com.skyrocket.core.product.studio.definition.CoveragePricing;
import com.skyrocket.core.product.studio.definition.Deductible;
import com.skyrocket.core.product.studio.definition.DeductibleType;
import com.skyrocket.core.product.studio.definition.Inclusion;
import com.skyrocket.core.product.studio.definition.Limit;
import com.skyrocket.core.product.studio.definition.LimitType;
import com.skyrocket.core.product.studio.definition.Plan;
import com.skyrocket.core.product.studio.definition.PricingStep;
import com.skyrocket.core.product.studio.definition.ProductDefinition;
import com.skyrocket.core.product.studio.definition.Question;
import com.skyrocket.core.product.studio.definition.QuestionOption;
import com.skyrocket.core.product.studio.definition.Questionnaire;
import com.skyrocket.core.product.studio.definition.QuestionnaireStep;
import com.skyrocket.core.product.studio.definition.StepType;
import com.skyrocket.core.referential.JurisdictionPack;
import com.skyrocket.kernel.error.LocalizedMessage;
import com.skyrocket.kernel.money.Money;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Contrôles automatiques d'une version de produit (§4.5), toujours rendus dans le même ordre :
 * {@code STRUCTURE} (n°1), {@code COVERAGE_ATTRIBUTES} (n°2, en partie), {@code MOTOR_LIABILITY} (n°3),
 * {@code AMOUNTS} et {@code TRANSLATIONS} (n°12), {@code REGULATORY_FLOOR} (n°4 : tarif minimum RC du pack
 * juridictionnel), {@code TAXES_AND_FEES} (n°5 : catégories fiscales et coût de police résolus par le pack),
 * {@code QUESTIONNAIRE} (n°8), {@code COMMISSIONS} (n°9 : taux par canal bornés au plafond du pack),
 * {@code PRICING} (modèle tarifaire complet et compilable) et {@code TESTS} (n°10 : jeux de tests au vert et
 * couvrants). Une version ne se soumet que si tous réussissent.
 */
public final class ProductChecks {

    static final Set<String> MOTOR_LINES = Set.of("AUTOMOBILE", "DEUX_TROIS_ROUES");
    private static final BigDecimal HUNDRED = BigDecimal.valueOf(100);

    private ProductChecks() {}

    /**
     * Les onze contrôles. {@code pack} est le pack juridictionnel en vigueur à {@code date}, la date de référence
     * de la version (null si aucun) ; {@code pricing} et {@code tests} sont les constats déjà établis par la
     * compilation du modèle tarifaire et par ses jeux de tests (paquet {@code pricing}, qui dépend de celui-ci).
     */
    public static List<CheckResult> run(
            ProductHeader header,
            ProductDefinition definition,
            JurisdictionPack pack,
            LocalDate date,
            List<Finding> pricing,
            List<Finding> tests) {
        return List.of(
                CheckResult.of("STRUCTURE", structure(definition)),
                CheckResult.of("COVERAGE_ATTRIBUTES", coverageAttributes(definition)),
                CheckResult.of("MOTOR_LIABILITY", motorLiability(header, definition)),
                CheckResult.of("AMOUNTS", amounts(header, definition)),
                CheckResult.of("TRANSLATIONS", translations(definition)),
                CheckResult.of("REGULATORY_FLOOR", regulatoryFloor(header, definition, pack, date)),
                CheckResult.of("TAXES_AND_FEES", taxesAndFees(header, definition, pack, date)),
                CheckResult.of("QUESTIONNAIRE", QuestionnaireChecks.check(definition)),
                CheckResult.of("COMMISSIONS", CommissionChecks.check(definition, pack)),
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

    /**
     * Branches automobiles : le pack en vigueur fixe le tarif minimum RC de la branche, et chaque responsabilité
     * civile obligatoire se termine par ce plancher (étape {@code FLOOR}, source {@code JURISDICTION_PACK}).
     */
    static List<Finding> regulatoryFloor(
            ProductHeader header, ProductDefinition definition, JurisdictionPack pack, LocalDate date) {
        List<Finding> findings = new ArrayList<>();
        if (!MOTOR_LINES.contains(header.lineOfBusiness())) {
            return findings;
        }
        if (pack == null) {
            findings.add(finding("/pricing",
                    "Aucun pack juridictionnel " + header.jurisdiction() + " en vigueur au " + date
                            + " : le tarif minimum RC ne peut pas être vérifié.",
                    "No " + header.jurisdiction() + " jurisdiction pack in force on " + date
                            + ": the compulsory liability minimum cannot be checked."));
        } else if (pack.motorLiabilityMinimum(header.lineOfBusiness()).isEmpty()) {
            findings.add(finding("/pricing",
                    "Le pack " + pack.id() + " ne fixe pas encore de tarif minimum RC pour la branche "
                            + header.lineOfBusiness() + " (à saisir par la Direction Technique).",
                    "The " + pack.id() + " pack does not yet set a compulsory liability minimum for the "
                            + header.lineOfBusiness() + " line (to be entered by the Technical Department)."));
        }
        List<CoveragePricing> components = definition.pricing() == null ? List.of() : definition.pricing().coverages();
        for (Coverage coverage : definition.coverages()) {
            if (coverage.nature() != CoverageNature.LIABILITY || !coverage.mandatoryByLaw()) {
                continue;
            }
            int index = -1;
            for (int i = 0; i < components.size() && index < 0; i++) {
                if (components.get(i).coverage().equals(coverage.code())) {
                    index = i;
                }
            }
            if (index < 0) {
                findings.add(finding("/pricing/coverages",
                        "La garantie " + coverage.code() + " n'a pas de composant tarifaire : il doit se terminer"
                                + " par le tarif minimum RC du pack (étape FLOOR, source JURISDICTION_PACK).",
                        "Coverage " + coverage.code() + " has no pricing component: it must end with the pack's"
                                + " compulsory liability minimum (FLOOR step, JURISDICTION_PACK source)."));
                continue;
            }
            // Seules les étapes de durée suivent le tarif minimum : il vaut pour une année (§4.3).
            List<PricingStep> steps = components.get(index).steps().stream()
                    .filter(step -> step.type() != StepType.DURATION)
                    .toList();
            PricingStep last = steps.isEmpty() ? null : steps.getLast();
            if (last == null || last.type() != StepType.FLOOR || !PricingStep.JURISDICTION_PACK.equals(last.source())) {
                findings.add(finding("/pricing/coverages/" + index + "/steps",
                        "La garantie " + coverage.code() + " doit se terminer par le tarif minimum RC du pack (étape"
                                + " FLOOR, source JURISDICTION_PACK), appliqué après les autres étapes ; seules les étapes"
                                + " de durée (DURATION) peuvent le suivre.",
                        "Coverage " + coverage.code() + " must end with the pack's compulsory liability minimum"
                                + " (FLOOR step, JURISDICTION_PACK source), applied after the other steps; only term steps"
                                + " (DURATION) may follow it."));
            }
        }
        return findings;
    }

    /**
     * Le pack en vigueur résout les taxes et frais du produit : même devise, catégorie fiscale de chaque garantie
     * connue du pack, barème de coût de police pour la branche.
     */
    static List<Finding> taxesAndFees(
            ProductHeader header, ProductDefinition definition, JurisdictionPack pack, LocalDate date) {
        List<Finding> findings = new ArrayList<>();
        if (pack == null) {
            findings.add(finding("",
                    "Aucun pack juridictionnel " + header.jurisdiction() + " en vigueur au " + date
                            + " : les taxes et frais ne peuvent pas être résolus.",
                    "No " + header.jurisdiction() + " jurisdiction pack in force on " + date
                            + ": taxes and fees cannot be resolved."));
            return findings;
        }
        if (pack.currency() != header.currency()) {
            findings.add(finding("",
                    "Le pack " + pack.id() + " est en " + pack.currency() + " et le produit en " + header.currency()
                            + " : la quittance ne peut pas être établie.",
                    "The " + pack.id() + " pack is in " + pack.currency() + " and the product in "
                            + header.currency() + ": the invoice cannot be drawn up."));
        }
        List<String> known = pack.taxCategories().stream().map(JurisdictionPack.TaxCategory::code).sorted().toList();
        String knownFr = known.isEmpty() ? "aucune" : String.join(", ", known);
        String knownEn = known.isEmpty() ? "none" : String.join(", ", known);
        for (int i = 0; i < definition.coverages().size(); i++) {
            String category = definition.coverages().get(i).taxCategory();
            if (!isBlank(category) && !pack.hasTaxCategory(category)) {
                findings.add(finding("/coverages/" + i + "/taxCategory",
                        "Catégorie fiscale " + category + " inconnue du pack " + pack.id() + " ; catégories du pack : "
                                + knownFr + ".",
                        "Tax category " + category + " is unknown to the " + pack.id() + " pack; pack categories: "
                                + knownEn + "."));
            }
        }
        if (pack.policyFees(header.lineOfBusiness()).isEmpty()) {
            findings.add(finding("",
                    "Le pack " + pack.id() + " ne fixe pas encore de coût de police pour la branche "
                            + header.lineOfBusiness() + " (à saisir par la Direction Technique).",
                    "The " + pack.id() + " pack does not yet set a policy fee for the " + header.lineOfBusiness()
                            + " line (to be entered by the Technical Department)."));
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
        Questionnaire questionnaire = definition.questionnaire();
        if (questionnaire != null) {
            for (int i = 0; i < questionnaire.steps().size(); i++) {
                QuestionnaireStep step = questionnaire.steps().get(i);
                translation(findings, "/questionnaire/steps/" + i + "/title", "titre de l'étape " + step.code(),
                        "title of step " + step.code(), step.title());
            }
            for (int i = 0; i < questionnaire.questions().size(); i++) {
                Question question = questionnaire.questions().get(i);
                String pointer = "/questionnaire/questions/" + i;
                translation(findings, pointer + "/label", "libellé de la question " + question.code(),
                        "label of question " + question.code(), question.label());
                if (question.help() != null) {
                    translation(findings, pointer + "/help", "aide de la question " + question.code(),
                            "help of question " + question.code(), question.help());
                }
                for (int j = 0; j < question.options().size(); j++) {
                    QuestionOption option = question.options().get(j);
                    translation(findings, pointer + "/options/" + j + "/label",
                            "libellé de l'option " + option.value() + " de la question " + question.code(),
                            "label of option " + option.value() + " of question " + question.code(), option.label());
                }
            }
        }
        return findings;
    }

    /** Texte du questionnaire : français et anglais présents. */
    private static void translation(List<Finding> findings, String pointer, String fr, String en, LocalizedText text) {
        if (isBlank(text.fr())) {
            findings.add(finding(pointer + "/fr", "Texte français manquant : " + fr + ".", "Missing French text: " + en + "."));
        }
        if (isBlank(text.en())) {
            findings.add(finding(pointer + "/en", "Traduction anglaise manquante : " + fr + ".",
                    "Missing English translation: " + en + "."));
        }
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
