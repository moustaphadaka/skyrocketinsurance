package com.skyrocket.core.product.studio.pricing;

import com.skyrocket.core.product.studio.definition.CoveragePricing;
import com.skyrocket.core.product.studio.definition.Inclusion;
import com.skyrocket.core.product.studio.definition.InstalmentPlan;
import com.skyrocket.core.product.studio.definition.Plan;
import com.skyrocket.core.product.studio.definition.PlanCoverage;
import com.skyrocket.core.product.studio.definition.PricingRule;
import com.skyrocket.core.product.studio.definition.PricingStep;
import com.skyrocket.core.product.studio.definition.PricingVariable;
import com.skyrocket.core.product.studio.definition.ProductDefinition;
import com.skyrocket.core.product.studio.definition.StepType;
import com.skyrocket.core.referential.JurisdictionPack;
import com.skyrocket.kernel.error.BusinessException;
import com.skyrocket.kernel.error.ErrorCode;
import com.skyrocket.kernel.error.FieldViolation;
import com.skyrocket.kernel.error.LocalizedMessage;
import com.skyrocket.kernel.money.CurrencyCode;
import com.skyrocket.kernel.money.RoundingRule;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import tools.jackson.databind.JsonNode;

/**
 * Exécute un modèle tarifaire compilé (§4.3) : vérifie la demande, calcule la prime de chaque garantie
 * tarifée (incluses dans la formule et options demandées) en {@code double}, l'arrondit à la précision de
 * la devise (demi vers le haut) et fait le total. Chaque étape laisse une trace.
 */
public final class PricingEngine {

    private PricingEngine() {}

    /**
     * @throws BusinessException {@code VALIDATION_FAILED} si la demande est fausse (pointeurs {@code /plan},
     *     {@code /options/i}, {@code /inputs/code})
     * @throws PricingFailure si le modèle n'est pas exécutable ou si un calcul est impossible
     */
    public static PricingResult price(
            CompiledPricing compiled, ProductDefinition definition, PricingContext context, PricingRequest request) {
        CurrencyCode currency = context.currency();
        if (!compiled.executable()) {
            throw new PricingFailure("/pricing", LocalizedMessage.of(
                    "Le modèle tarifaire n'est pas exécutable : corrigez les constats du contrôle PRICING.",
                    "The pricing model cannot run: fix the findings of the PRICING check."));
        }
        List<FieldViolation> violations = new ArrayList<>();
        Plan plan = plan(definition, request, violations);
        List<String> coverages = plan == null ? List.of() : coverages(plan, request, violations);
        Map<String, Object> values = values(compiled, request, violations);
        int months = termMonths(compiled, values, violations);
        InstalmentPlan.Option option = instalmentOption(compiled, values, months, violations);
        if (!violations.isEmpty()) {
            throw new BusinessException(
                    ErrorCode.VALIDATION_FAILED,
                    LocalizedMessage.of(
                            "La demande de tarification est incorrecte (" + violations.size()
                                    + " erreur(s)) : voir errors.",
                            "The pricing request is invalid (" + violations.size() + " error(s)): see errors."),
                    violations,
                    List.of());
        }
        requireComponents(compiled, definition, plan, coverages);
        List<RuleOutcome> rules = rules(compiled, values, plan.code());
        List<CoveragePremium> premiums = new ArrayList<>();
        BigDecimal total = BigDecimal.ZERO.setScale(currency.decimals());
        for (String coverage : coverages) {
            CoveragePremium premium = coverage(compiled, coverage, values, months, option, currency);
            premiums.add(premium);
            total = total.add(premium.premium());
        }
        Invoice invoice = invoice(definition, context, premiums, total);
        int count = option == null || option.months() >= months ? 1 : months / option.months();
        int period = option == null ? months : Math.min(option.months(), months);
        return new PricingResult(currency, plan.code(), premiums, total, context.pack(), invoice, months,
                schedule(invoice, context, count, period), rules);
    }

    /** Règles de souscription dont la condition est vraie pour cette saisie et cette formule, dans leur ordre. */
    private static List<RuleOutcome> rules(CompiledPricing compiled, Map<String, Object> values, String plan) {
        if (compiled.rules().isEmpty()) {
            return List.of();
        }
        Map<String, Object> scope = new HashMap<>(values);
        scope.putIfAbsent(PricingCompiler.PLAN, plan);
        List<RuleOutcome> triggered = new ArrayList<>();
        for (CompiledRule rule : compiled.rules()) {
            if (PricingCompiler.condition(rule.condition(), scope, rule.pointer())) {
                PricingRule definition = rule.rule();
                triggered.add(new RuleOutcome(
                        definition.code(), definition.effect(), definition.message(), definition.level()));
            }
        }
        return triggered;
    }

    /** Durée en mois : valeur entière de la variable de durée, 12 sans variable de durée. */
    private static int termMonths(CompiledPricing compiled, Map<String, Object> values, List<FieldViolation> violations) {
        String variable = compiled.termVariable();
        if (variable == null || !(values.get(variable) instanceof Double months)) {
            return 12;
        }
        if (months != Math.rint(months)) {
            violations.add(violation("/inputs/" + variable, "INVALID_VALUE",
                    "Nombre entier de mois attendu.", "Whole number of months expected."));
            return 12;
        }
        return months.intValue();
    }

    /**
     * Option de fractionnement choisie (null sans fractionnement) : une période au moins égale à la durée donne une
     * seule échéance, une période plus courte doit diviser la durée.
     */
    private static InstalmentPlan.Option instalmentOption(
            CompiledPricing compiled, Map<String, Object> values, int months, List<FieldViolation> violations) {
        InstalmentPlan plan = compiled.instalments();
        if (plan == null || !(values.get(plan.variable()) instanceof String value)) {
            return null;
        }
        String at = "/inputs/" + plan.variable();
        Optional<InstalmentPlan.Option> option =
                plan.options().stream().filter(candidate -> candidate.value().equals(value)).findFirst();
        if (option.isEmpty()) {
            String allowed = String.join(", ", plan.options().stream().map(InstalmentPlan.Option::value).toList());
            violations.add(violation(at, "UNKNOWN_VALUE",
                    "Fractionnement non proposé ; options : " + allowed + ".",
                    "Instalment option not offered; options: " + allowed + "."));
            return null;
        }
        int period = option.get().months();
        if (period < months && months % period != 0) {
            violations.add(violation(at, "INCOMPATIBLE",
                    "Un paiement tous les " + period + " mois ne divise pas une durée de " + months + " mois.",
                    "A payment every " + period + " months does not divide a " + months + "-month term."));
            return null;
        }
        return option.get();
    }

    /**
     * Échéancier de la quittance : {@code count} échéances, la k-ième à la date d'effet plus (k - 1) × {@code period}
     * mois. Chaque échéance après la première reçoit sa part de la prime nette et des taxes, arrondie à la précision de
     * la devise, et son montant suit la règle d'arrondi du pack ; la première porte le coût de police et tous les
     * restes, de sorte que la somme des échéances soit exactement la quittance.
     */
    private static List<Instalment> schedule(Invoice invoice, PricingContext context, int count, int period) {
        if (invoice == null) {
            return List.of();
        }
        int scale = context.currency().decimals();
        RoundingRule rounding = context.pack().invoiceRounding();
        BigDecimal fee = invoice.policyFee() == null ? BigDecimal.ZERO.setScale(scale) : invoice.policyFee();
        BigDecimal taxes = invoice.taxes().stream().map(TaxLine::amount).reduce(BigDecimal.ZERO.setScale(scale), BigDecimal::add);
        BigDecimal divisor = BigDecimal.valueOf(count);
        BigDecimal net = invoice.netPremium().divide(divisor, scale, RoundingMode.HALF_UP);
        BigDecimal tax = taxes.divide(divisor, scale, RoundingMode.HALF_UP);
        BigDecimal subtotal = net.add(tax);
        BigDecimal amount = rounding == null ? subtotal : rounding.apply(subtotal);
        BigDecimal others = BigDecimal.valueOf(count - 1L);
        LocalDate start = context.date();
        List<Instalment> schedule = new ArrayList<>();
        BigDecimal firstNet = invoice.netPremium().subtract(net.multiply(others));
        BigDecimal firstTaxes = taxes.subtract(tax.multiply(others));
        BigDecimal firstAmount = invoice.total().subtract(amount.multiply(others));
        schedule.add(new Instalment(1, start, firstNet, fee, firstTaxes,
                firstAmount.subtract(firstNet).subtract(fee).subtract(firstTaxes), firstAmount));
        BigDecimal zero = BigDecimal.ZERO.setScale(scale);
        for (int k = 2; k <= count; k++) {
            schedule.add(new Instalment(k, start.plusMonths((long) (k - 1) * period), net, zero, tax,
                    amount.subtract(subtotal), amount));
        }
        return schedule;
    }

    /**
     * Quittance (§4.5 n°5) : coût de police selon le barème de la branche, chaque taxe sur les primes de ses
     * catégories (et le coût de police si elle l'inclut), arrondie à la précision de la devise et omise si son
     * assiette est nulle ; l'arrondi du total, hors assiette, porte le TTC sur l'incrément du pack.
     */
    private static Invoice invoice(
            ProductDefinition definition, PricingContext context, List<CoveragePremium> premiums, BigDecimal net) {
        JurisdictionPack pack = context.pack();
        if (pack == null || pack.currency() != context.currency()) {
            return null;
        }
        int scale = context.currency().decimals();
        BigDecimal fee = pack.policyFees(context.lineOfBusiness()).map(fees -> fees.fee(net)).orElse(null);
        BigDecimal taxedFee = fee == null ? BigDecimal.ZERO : fee;
        Map<String, String> categories = new HashMap<>();
        definition.coverages().forEach(coverage -> categories.put(coverage.code(), coverage.taxCategory()));
        List<TaxLine> taxes = new ArrayList<>();
        BigDecimal subtotal = net.add(taxedFee);
        for (JurisdictionPack.Tax tax : pack.taxes()) {
            BigDecimal base = tax.includeFees() ? taxedFee : BigDecimal.ZERO;
            for (CoveragePremium premium : premiums) {
                // Une garantie sans catégorie fiscale n'entre dans aucune assiette (TAXES_AND_FEES le signale).
                String category = categories.get(premium.coverage());
                if (category != null && tax.categories().contains(category)) {
                    base = base.add(premium.premium());
                }
            }
            if (base.signum() == 0) {
                continue;
            }
            BigDecimal amount = base.multiply(tax.rate()).setScale(scale, RoundingMode.HALF_UP);
            taxes.add(new TaxLine(tax.code(), tax.label(), tax.rate(), base, amount));
            subtotal = subtotal.add(amount);
        }
        BigDecimal rounding = pack.invoiceRounding() == null
                ? BigDecimal.ZERO.setScale(scale)
                : pack.invoiceRounding().apply(subtotal).subtract(subtotal);
        return new Invoice(net, fee, taxes, rounding, subtotal.add(rounding));
    }

    private static Plan plan(ProductDefinition definition, PricingRequest request, List<FieldViolation> violations) {
        if (request.plan() == null) {
            violations.add(violation("/plan", "REQUIRED", "Champ obligatoire.", "Required field."));
            return null;
        }
        Optional<Plan> plan = definition.plans().stream().filter(p -> p.code().equals(request.plan())).findFirst();
        if (plan.isEmpty()) {
            String allowed = String.join(", ", definition.plans().stream().map(Plan::code).toList());
            violations.add(violation("/plan", "UNKNOWN_VALUE",
                    "Formule inconnue ; formules du produit : " + allowed + ".",
                    "Unknown plan; plans of the product: " + allowed + "."));
            return null;
        }
        return plan.get();
    }

    /**
     * Une formule peut citer une garantie absente de la définition (constat du contrôle STRUCTURE, enregistré
     * avec le brouillon) : elle n'a pas de composant tarifaire, et le calcul échoue au pointeur de la citation.
     */
    private static void requireComponents(
            CompiledPricing compiled, ProductDefinition definition, Plan plan, List<String> coverages) {
        for (String coverage : coverages) {
            if (!compiled.steps().containsKey(coverage)) {
                int planIndex = definition.plans().indexOf(plan);
                int position = plan.coverages().stream().map(PlanCoverage::coverageCode).toList().indexOf(coverage);
                throw new PricingFailure(
                        "/plans/" + planIndex + "/coverages/" + position + "/coverageCode",
                        LocalizedMessage.of(
                                "La formule " + plan.code() + " cite la garantie " + coverage
                                        + ", absente de la définition : corrigez le contrôle STRUCTURE.",
                                "Plan " + plan.code() + " refers to coverage " + coverage
                                        + ", which is not in the definition: fix the STRUCTURE check."));
            }
        }
    }

    /** Garanties tarifées, dans l'ordre de la formule : incluses, puis options demandées. */
    private static List<String> coverages(Plan plan, PricingRequest request, List<FieldViolation> violations) {
        List<String> optional = plan.coverages().stream()
                .filter(item -> item.inclusion() == Inclusion.OPTIONAL)
                .map(PlanCoverage::coverageCode)
                .toList();
        for (int i = 0; i < request.options().size(); i++) {
            if (!optional.contains(request.options().get(i))) {
                String allowed = optional.isEmpty() ? "aucune" : String.join(", ", optional);
                String allowedEn = optional.isEmpty() ? "none" : String.join(", ", optional);
                violations.add(violation("/options/" + i, "UNKNOWN_VALUE",
                        "Option absente de la formule " + plan.code() + " ; options possibles : " + allowed + ".",
                        "Option not offered by plan " + plan.code() + "; possible options: " + allowedEn + "."));
            }
        }
        return plan.coverages().stream()
                .filter(item -> item.inclusion() == Inclusion.INCLUDED
                        || request.options().contains(item.coverageCode()))
                .map(PlanCoverage::coverageCode)
                .toList();
    }

    /** Valeurs des variables pour CEL : Double, String ou Boolean ; chaque erreur a son pointeur. */
    private static Map<String, Object> values(
            CompiledPricing compiled, PricingRequest request, List<FieldViolation> violations) {
        Map<String, Object> values = new HashMap<>();
        Map<String, PricingVariable> declared = new HashMap<>();
        compiled.model().variables().forEach(variable -> declared.put(variable.code(), variable));
        for (String name : request.inputs().keySet()) {
            if (!declared.containsKey(name)) {
                violations.add(violation("/inputs/" + name, "UNKNOWN_FIELD",
                        "Variable tarifaire inconnue ; variables : " + String.join(", ", declared.keySet()) + ".",
                        "Unknown pricing variable; variables: " + String.join(", ", declared.keySet()) + "."));
            }
        }
        for (PricingVariable variable : compiled.model().variables()) {
            String at = "/inputs/" + variable.code();
            JsonNode input = request.inputs().get(variable.code());
            if (input == null || input.isNull()) {
                violations.add(violation(at, "REQUIRED", "Valeur obligatoire.", "Value required."));
                continue;
            }
            switch (variable.type()) {
                case NUMBER -> {
                    if (!input.isNumber()) {
                        violations.add(violation(at, "INVALID_TYPE", "Nombre JSON attendu.", "JSON number expected."));
                        continue;
                    }
                    BigDecimal number = input.decimalValue();
                    if ((variable.minimum() != null && number.compareTo(variable.minimum()) < 0)
                            || (variable.maximum() != null && number.compareTo(variable.maximum()) > 0)) {
                        String bounds = bounds(variable);
                        violations.add(violation(at, "OUT_OF_RANGE",
                                "Valeur hors des bornes " + bounds + ".", "Value outside the bounds " + bounds + "."));
                        continue;
                    }
                    values.put(variable.code(), input.doubleValue());
                }
                case TEXT -> {
                    if (!input.isString()) {
                        violations.add(violation(at, "INVALID_TYPE", "Texte attendu.", "String expected."));
                        continue;
                    }
                    if (!variable.values().isEmpty() && !variable.values().contains(input.asString())) {
                        String allowed = String.join(", ", variable.values());
                        violations.add(violation(at, "UNKNOWN_VALUE",
                                "Valeur inconnue ; valeurs admises : " + allowed + ".",
                                "Unknown value; allowed values: " + allowed + "."));
                        continue;
                    }
                    values.put(variable.code(), input.asString());
                }
                case BOOLEAN -> {
                    if (!input.isBoolean()) {
                        violations.add(violation(at, "INVALID_TYPE", "true ou false attendu.", "true or false expected."));
                        continue;
                    }
                    values.put(variable.code(), input.booleanValue());
                }
            }
        }
        return values;
    }

    private static String bounds(PricingVariable variable) {
        String minimum = variable.minimum() == null ? "" : variable.minimum().toPlainString();
        String maximum = variable.maximum() == null ? "" : variable.maximum().toPlainString();
        return "[" + minimum + " ; " + maximum + "]";
    }

    private static CoveragePremium coverage(
            CompiledPricing compiled,
            String coverage,
            Map<String, Object> inputs,
            int months,
            InstalmentPlan.Option option,
            CurrencyCode currency) {
        Map<String, Object> values = new HashMap<>(inputs);
        List<TraceStep> trace = new ArrayList<>();
        for (CompiledStep step : compiled.steps().get(coverage)) {
            switch (step) {
                case CompiledStep.Table table -> {
                    CompiledTable.Lookup lookup = table.table().lookup(values);
                    double value = finite(lookup.result(), step);
                    values.put(table.into(), value);
                    trace.add(new TraceStep(step.index(), StepType.TABLE, table.table().code(), table.into(),
                            shown(value), lookup.rows(), List.of(), null, null));
                }
                case CompiledStep.Formula formula -> {
                    double value = finite(PricingCompiler.number(formula.program(), values, step.pointer()), step);
                    values.put(formula.into(), value);
                    trace.add(new TraceStep(step.index(), StepType.FORMULA, null, formula.into(), shown(value),
                            List.of(), List.of(), null, null));
                }
                case CompiledStep.Coefficients coefficients -> {
                    double premium = (double) values.get(PricingCompiler.PREMIUM);
                    List<String> applied = new ArrayList<>();
                    for (CompiledStep.CompiledFactor factor : coefficients.factors()) {
                        if (PricingCompiler.condition(factor.condition(), values, factor.pointer())) {
                            premium *= factor.factor();
                            applied.add(factor.code());
                        }
                    }
                    premium = finite(premium, step);
                    values.put(PricingCompiler.PREMIUM, premium);
                    trace.add(new TraceStep(step.index(), StepType.COEFFICIENTS, null, PricingCompiler.PREMIUM,
                            shown(premium), List.of(), applied, null, null));
                }
                case CompiledStep.PackFloor packFloor -> {
                    CompiledTable.Lookup lookup = packFloor.table().lookup(values);
                    double minimum = finite(lookup.result(), step);
                    double premium = Math.max((double) values.get(PricingCompiler.PREMIUM), minimum);
                    values.put(PricingCompiler.PREMIUM, premium);
                    trace.add(new TraceStep(step.index(), StepType.FLOOR, packFloor.table().code(),
                            PricingCompiler.PREMIUM, shown(premium), lookup.rows(), List.of(),
                            PricingStep.JURISDICTION_PACK, null));
                }
                case CompiledStep.Adjustment adjustment -> {
                    double coefficient = 1 + (double) values.get(adjustment.variable()) / 100;
                    double premium = finite((double) values.get(PricingCompiler.PREMIUM) * coefficient, step);
                    values.put(PricingCompiler.PREMIUM, premium);
                    trace.add(new TraceStep(step.index(), StepType.ADJUSTMENT, null, PricingCompiler.PREMIUM,
                            shown(premium), List.of(), List.of(adjustment.variable()), null, shown(coefficient)));
                }
                case CompiledStep.Duration duration -> {
                    CompiledTable.Lookup lookup = duration.table() == null ? null : duration.table().lookup(values);
                    double coefficient = lookup == null ? months / 12.0 : finite(lookup.result(), step);
                    double premium = finite((double) values.get(PricingCompiler.PREMIUM) * coefficient, step);
                    values.put(PricingCompiler.PREMIUM, premium);
                    trace.add(new TraceStep(step.index(), StepType.DURATION,
                            lookup == null ? null : duration.table().code(), PricingCompiler.PREMIUM, shown(premium),
                            lookup == null ? List.of() : lookup.rows(), List.of(),
                            lookup == null ? TraceStep.PRORATA : null, shown(coefficient)));
                }
                case CompiledStep.Floor floor -> {
                    double premium = Math.max((double) values.get(PricingCompiler.PREMIUM), floor.minimum());
                    values.put(PricingCompiler.PREMIUM, premium);
                    trace.add(new TraceStep(step.index(), StepType.FLOOR, null, PricingCompiler.PREMIUM,
                            shown(premium), List.of(), List.of(), null, null));
                }
            }
        }
        double premium = (double) values.get(PricingCompiler.PREMIUM);
        if (option != null) {
            double coefficient = 1 + option.loading().doubleValue() / 100;
            premium = premium * coefficient;
            trace.add(new TraceStep(compiled.steps().get(coverage).size(), StepType.INSTALMENT, null,
                    PricingCompiler.PREMIUM, shown(premium), List.of(), List.of(option.value()), null,
                    shown(coefficient)));
        }
        if (premium < 0) {
            throw new PricingFailure(coveragePointer(compiled, coverage), LocalizedMessage.of(
                    "La prime de " + coverage + " est négative (" + CompiledTable.display(premium) + ").",
                    "The premium of " + coverage + " is negative (" + CompiledTable.display(premium) + ")."));
        }
        return new CoveragePremium(
                coverage, BigDecimal.valueOf(premium).setScale(currency.decimals(), RoundingMode.HALF_UP), trace);
    }

    private static String coveragePointer(CompiledPricing compiled, String coverage) {
        List<CoveragePricing> coverages = compiled.model().coverages();
        for (int i = 0; i < coverages.size(); i++) {
            if (coverages.get(i).coverage().equals(coverage)) {
                return "/pricing/coverages/" + i;
            }
        }
        return "/pricing/coverages";
    }

    private static double finite(double value, CompiledStep step) {
        if (!Double.isFinite(value)) {
            throw new PricingFailure(step.pointer(), LocalizedMessage.of(
                    "Cette étape donne une valeur non finie (" + value + ") : division par zéro ?",
                    "This step yields a non-finite value (" + value + "): division by zero?"));
        }
        return value;
    }

    /** Valeur affichée dans la trace : 6 décimales au plus. */
    private static BigDecimal shown(double value) {
        BigDecimal shown = BigDecimal.valueOf(value).setScale(6, RoundingMode.HALF_UP).stripTrailingZeros();
        return shown.scale() < 0 ? shown.setScale(0) : shown;
    }

    private static FieldViolation violation(String pointer, String code, String fr, String en) {
        return new FieldViolation(pointer, code, LocalizedMessage.of(fr, en));
    }
}
