package com.skyrocket.core.product.studio.pricing;

import com.skyrocket.core.product.LocalizedText;
import com.skyrocket.core.product.studio.checks.Finding;
import com.skyrocket.core.product.studio.definition.Coverage;
import com.skyrocket.core.product.studio.definition.CoveragePricing;
import com.skyrocket.core.product.studio.definition.DecisionTable;
import com.skyrocket.core.product.studio.definition.Factor;
import com.skyrocket.core.product.studio.definition.HitPolicy;
import com.skyrocket.core.product.studio.definition.PricingModel;
import com.skyrocket.core.product.studio.definition.PricingStep;
import com.skyrocket.core.product.studio.definition.PricingVariable;
import com.skyrocket.core.product.studio.definition.ProductDefinition;
import com.skyrocket.core.product.studio.definition.TableRow;
import com.skyrocket.core.product.studio.definition.VariableType;
import com.skyrocket.core.referential.JurisdictionPack;
import com.skyrocket.kernel.error.LocalizedMessage;
import dev.cel.bundle.Cel;
import dev.cel.bundle.CelFactory;
import dev.cel.common.CelAbstractSyntaxTree;
import dev.cel.common.CelIssue;
import dev.cel.common.CelOptions;
import dev.cel.common.CelValidationException;
import dev.cel.common.types.CelType;
import dev.cel.common.types.SimpleType;
import dev.cel.runtime.CelEvaluationException;
import dev.cel.runtime.CelRuntime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.BiConsumer;

/**
 * Compile le modèle tarifaire d'une définition (§4.3) : analyse les cellules des tables, vérifie les
 * références et compile chaque expression CEL dans l'environnement de son étape (variables tarifaires et
 * valeurs déjà calculées, de type {@code double}). Les erreurs deviennent des constats pointés ; une
 * étape fautive ne cache pas les suivantes (sa valeur reste déclarée).
 */
public final class PricingCompiler {

    /** Valeur calculée par chaque composant tarifaire : la prime de la garantie. */
    public static final String PREMIUM = "premium";

    private static final Set<String> RESERVED = Set.of(
            PREMIUM, "as", "break", "const", "continue", "else", "false", "for", "function", "if", "import", "in",
            "let", "loop", "package", "namespace", "null", "return", "true", "var", "void", "while");

    private static final CelOptions OPTIONS =
            CelOptions.current().enableHeterogeneousNumericComparisons(true).build();

    private PricingCompiler() {}

    public static CompiledPricing compile(ProductDefinition definition, PricingContext context) {
        PricingModel model = definition.pricing();
        if (model == null) {
            return new CompiledPricing(null, Map.of(), Map.of(), List.of(finding(
                    "/pricing",
                    "Le modèle tarifaire n'est pas saisi : chaque garantie doit avoir un composant tarifaire.",
                    "The pricing model is missing: every coverage needs a pricing component.")));
        }
        return new Compilation(definition, model, context).run();
    }

    static Finding finding(String pointer, String fr, String en) {
        return new Finding(pointer, LocalizedMessage.of(fr, en));
    }

    /** Évalue une expression numérique compilée ; refuse un résultat qui n'est pas un nombre. */
    static double number(CelRuntime.Program program, Map<String, Object> values, String pointer) {
        Object result = evaluate(program, values, pointer);
        if (result instanceof Number number) {
            return number.doubleValue();
        }
        throw new PricingFailure(pointer, LocalizedMessage.of(
                "L'expression ne donne pas un nombre.", "The expression does not yield a number."));
    }

    static boolean condition(CelRuntime.Program program, Map<String, Object> values, String pointer) {
        return Boolean.TRUE.equals(evaluate(program, values, pointer));
    }

    private static Object evaluate(CelRuntime.Program program, Map<String, Object> values, String pointer) {
        try {
            return program.eval(values);
        } catch (CelEvaluationException e) {
            throw new PricingFailure(pointer, LocalizedMessage.of(
                    "Évaluation impossible : " + e.getMessage(), "Evaluation failed: " + e.getMessage()));
        }
    }

    private static final class Compilation {

        final ProductDefinition definition;
        final PricingModel model;
        final PricingContext context;
        final List<Finding> findings = new ArrayList<>();
        final Map<String, PricingVariable> variables = new LinkedHashMap<>();
        final Map<String, CompiledTable> tables = new LinkedHashMap<>();
        final Set<String> tableCodes = new HashSet<>();
        final Map<String, List<CompiledStep>> steps = new LinkedHashMap<>();

        Compilation(ProductDefinition definition, PricingModel model, PricingContext context) {
            this.definition = definition;
            this.model = model;
            this.context = context;
        }

        CompiledPricing run() {
            variables();
            tables();
            coverages();
            return new CompiledPricing(model, tables, steps, findings);
        }

        void add(String pointer, String fr, String en) {
            findings.add(finding(pointer, fr, en));
        }

        void variables() {
            for (int i = 0; i < model.variables().size(); i++) {
                PricingVariable variable = model.variables().get(i);
                String at = "/pricing/variables/" + i;
                if (variables.containsKey(variable.code())) {
                    add(at + "/code", "Code de variable en double : " + variable.code() + ".",
                            "Duplicate variable code: " + variable.code() + ".");
                    continue;
                }
                if (RESERVED.contains(variable.code())) {
                    add(at + "/code", "« " + variable.code() + " » est un nom réservé : choisissez-en un autre.",
                            "\"" + variable.code() + "\" is a reserved name: choose another one.");
                    continue;
                }
                variables.put(variable.code(), variable);
                if (variable.type() != VariableType.TEXT && !variable.values().isEmpty()) {
                    add(at + "/values", "La liste de valeurs est réservée aux variables de type TEXT.",
                            "A list of values is for TEXT variables only.");
                }
                variable.values().stream().filter(value -> value.contains(",")).findFirst().ifPresent(value -> add(
                        at + "/values", "Une valeur ne peut pas contenir de virgule : « " + value + " ».",
                        "A value cannot contain a comma: \"" + value + "\"."));
                if (variable.type() != VariableType.NUMBER
                        && (variable.minimum() != null || variable.maximum() != null)) {
                    add(at, "Les bornes sont réservées aux variables de type NUMBER.",
                            "Bounds are for NUMBER variables only.");
                }
                if (variable.minimum() != null
                        && variable.maximum() != null
                        && variable.minimum().compareTo(variable.maximum()) > 0) {
                    add(at, "Le minimum dépasse le maximum.", "The minimum exceeds the maximum.");
                }
            }
        }

        void tables() {
            for (int t = 0; t < model.tables().size(); t++) {
                DecisionTable table = model.tables().get(t);
                String at = "/pricing/tables/" + t;
                if (!tableCodes.add(table.code())) {
                    add(at + "/code", "Code de table en double : " + table.code() + ".",
                            "Duplicate table code: " + table.code() + ".");
                    continue;
                }
                CompiledTable compiled = table(table, at, false);
                if (compiled != null) {
                    tables.put(table.code(), compiled);
                }
            }
        }

        /**
         * Compile une table contre les variables du produit. Une table du pack ({@code pack}) est signalée au
         * pointeur {@code at} de son étape, ligne nommée dans le message ; une table du produit, à sa cellule.
         */
        CompiledTable table(DecisionTable table, String at, boolean pack) {
            int before = findings.size();
            List<VariableType> types = new ArrayList<>();
            Set<String> seen = new HashSet<>();
            if (table.inputs().isEmpty()) {
                report(table, at, pack, "/inputs", -1, "La table doit avoir au moins une entrée.",
                        "The table needs at least one input.");
            }
            for (int k = 0; k < table.inputs().size(); k++) {
                String input = table.inputs().get(k);
                PricingVariable variable = variables.get(input);
                if (variable == null && pack) {
                    add(at,
                            "La table " + table.code() + " du pack lit la variable " + input
                                    + " : déclarez-la dans le modèle tarifaire.",
                            "Pack table " + table.code() + " reads the " + input
                                    + " variable: declare it in the pricing model.");
                    types.add(null);
                } else if (variable == null || !seen.add(input)) {
                    report(table, at, pack, "/inputs/" + k, -1,
                            variable == null
                                    ? "Variable tarifaire inconnue : " + input + "."
                                    : "Entrée en double : " + input + ".",
                            variable == null ? "Unknown pricing variable: " + input + "." : "Duplicate input: " + input + ".");
                    types.add(null);
                } else {
                    types.add(variable.type());
                }
            }
            if (table.rows().isEmpty() && table.defaultResult() == null) {
                report(table, at, pack, "/rows", -1, "La table n'a aucune ligne ni valeur par défaut.",
                        "The table has no rows and no default value.");
            }
            List<List<CellCondition>> rows = new ArrayList<>();
            double[] results = new double[table.rows().size()];
            for (int r = 0; r < table.rows().size(); r++) {
                TableRow row = table.rows().get(r);
                String rowAt = "/rows/" + r;
                results[r] = row.result().doubleValue();
                if (row.when().size() != table.inputs().size()) {
                    report(table, at, pack, rowAt + "/when", r,
                            table.inputs().size() + " cellule(s) attendue(s), une par entrée : "
                                    + String.join(", ", table.inputs()) + ".",
                            table.inputs().size() + " cell(s) expected, one per input: "
                                    + String.join(", ", table.inputs()) + ".");
                    continue;
                }
                List<CellCondition> cells = new ArrayList<>();
                for (int c = 0; c < row.when().size(); c++) {
                    if (types.get(c) == null) {
                        continue;
                    }
                    String cellAt = rowAt + "/when/" + c;
                    int line = r;
                    cells.add(cell(row.when().get(c), variables.get(table.inputs().get(c)),
                            (fr, en) -> report(table, at, pack, cellAt, line, fr, en)));
                }
                rows.add(cells);
            }
            if (findings.size() != before) {
                return null;
            }
            return new CompiledTable(
                    table.code(),
                    at,
                    table.hitPolicy(),
                    table.inputs(),
                    rows,
                    results,
                    table.defaultResult() == null ? null : table.defaultResult().doubleValue());
        }

        /** Constat sur une table : à {@code at + suffix} pour le produit, à l'étape et ligne nommée pour le pack. */
        void report(DecisionTable table, String at, boolean pack, String suffix, int row, String fr, String en) {
            if (!pack) {
                add(at + suffix, fr, en);
                return;
            }
            String line = row < 0 ? "" : ", ligne " + (row + 1);
            String lineEn = row < 0 ? "" : ", row " + (row + 1);
            add(at, "Table " + table.code() + " du pack" + line + " : " + fr,
                    "Pack table " + table.code() + lineEn + ": " + en);
        }

        CellCondition cell(String text, PricingVariable variable, BiConsumer<String, String> report) {
            try {
                CellCondition condition = CellCondition.parse(text, variable.type());
                if (!variable.values().isEmpty()) {
                    for (Object literal : condition.literals()) {
                        if (!variable.values().contains(literal)) {
                            report.accept(
                                    "Valeur « " + literal + " » hors de la liste de " + variable.code() + " : "
                                            + String.join(", ", variable.values()) + ".",
                                    "Value \"" + literal + "\" is not in the list of " + variable.code() + ": "
                                            + String.join(", ", variable.values()) + ".");
                        }
                    }
                }
                return condition;
            } catch (CellCondition.SyntaxError e) {
                report.accept(e.message().fr(), e.message().en());
                return null;
            }
        }

        void coverages() {
            Map<String, Integer> priced = new HashMap<>();
            Set<String> known = new LinkedHashSet<>();
            definition.coverages().forEach(coverage -> known.add(coverage.code()));
            for (int c = 0; c < model.coverages().size(); c++) {
                CoveragePricing pricing = model.coverages().get(c);
                String at = "/pricing/coverages/" + c;
                if (!known.contains(pricing.coverage())) {
                    add(at + "/coverage", "Garantie inconnue de la définition : " + pricing.coverage() + ".",
                            "Coverage not in the definition: " + pricing.coverage() + ".");
                    continue;
                }
                if (priced.putIfAbsent(pricing.coverage(), c) != null) {
                    add(at + "/coverage", "Garantie déjà tarifée plus haut : " + pricing.coverage() + ".",
                            "Coverage already priced above: " + pricing.coverage() + ".");
                    continue;
                }
                steps(pricing, at);
            }
            for (int i = 0; i < definition.coverages().size(); i++) {
                Coverage coverage = definition.coverages().get(i);
                if (!priced.containsKey(coverage.code())) {
                    add("/coverages/" + i,
                            "La garantie " + coverage.code() + " n'a pas de composant tarifaire : ajoutez ses étapes"
                                    + " de calcul au modèle tarifaire.",
                            "Coverage " + coverage.code() + " has no pricing component: add its calculation steps to"
                                    + " the pricing model.");
                }
            }
        }

        void steps(CoveragePricing pricing, String at) {
            int before = findings.size();
            Set<String> assigned = new LinkedHashSet<>();
            List<CompiledStep> compiled = new ArrayList<>();
            for (int s = 0; s < pricing.steps().size(); s++) {
                PricingStep step = pricing.steps().get(s);
                String stepAt = at + "/steps/" + s;
                CompiledStep result = switch (step.type()) {
                    case TABLE -> table(step, s, stepAt, assigned);
                    case FORMULA -> formula(step, s, stepAt, assigned);
                    case COEFFICIENTS -> coefficients(step, s, stepAt, assigned);
                    case FLOOR -> floor(step, s, stepAt, assigned);
                    case ADJUSTMENT, DURATION, INSTALMENT -> {
                        add(stepAt + "/type", "Type d'étape pas encore exécutable : " + step.type() + ".",
                                "Step type not runnable yet: " + step.type() + ".");
                        yield null;
                    }
                };
                if (result != null) {
                    compiled.add(result);
                }
            }
            if (!assigned.contains(PREMIUM)) {
                add(at + "/steps",
                        "La prime (premium) n'est jamais calculée : ajoutez une étape dont le résultat va dans premium.",
                        "The premium is never computed: add a step whose result goes into premium.");
            }
            if (findings.size() == before) {
                steps.put(pricing.coverage(), compiled);
            }
        }

        CompiledStep table(PricingStep step, int index, String at, Set<String> assigned) {
            boolean intoValid = into(step, at, assigned);
            if (step.table() == null) {
                required(at + "/table", "TABLE");
                return null;
            }
            if (!tableCodes.contains(step.table())) {
                add(at + "/table", "Table inconnue : " + step.table() + ".", "Unknown table: " + step.table() + ".");
                return null;
            }
            CompiledTable table = tables.get(step.table());
            return intoValid && table != null ? new CompiledStep.Table(index, at, table, step.into()) : null;
        }

        CompiledStep formula(PricingStep step, int index, String at, Set<String> assigned) {
            Set<String> before = Set.copyOf(assigned);
            boolean intoValid = into(step, at, assigned);
            if (step.expression() == null) {
                required(at + "/expression", "FORMULA");
                return null;
            }
            CelRuntime.Program program = program(step.expression(), before, at + "/expression", false);
            return intoValid && program != null ? new CompiledStep.Formula(index, at, step.into(), program) : null;
        }

        CompiledStep coefficients(PricingStep step, int index, String at, Set<String> assigned) {
            if (step.factors().isEmpty()) {
                required(at + "/factors", "COEFFICIENTS");
                return null;
            }
            boolean ready = premiumReady(at, assigned);
            List<CompiledStep.CompiledFactor> factors = new ArrayList<>();
            Set<String> codes = new HashSet<>();
            for (int f = 0; f < step.factors().size(); f++) {
                Factor factor = step.factors().get(f);
                String factorAt = at + "/factors/" + f;
                if (!codes.add(factor.code())) {
                    add(factorAt + "/code", "Code de facteur en double : " + factor.code() + ".",
                            "Duplicate factor code: " + factor.code() + ".");
                    continue;
                }
                CelRuntime.Program condition = program(factor.when(), assigned, factorAt + "/when", true);
                if (condition != null) {
                    factors.add(new CompiledStep.CompiledFactor(
                            factor.code(), factorAt, condition, factor.factor().doubleValue()));
                }
            }
            return ready && factors.size() == step.factors().size()
                    ? new CompiledStep.Coefficients(index, at, factors)
                    : null;
        }

        CompiledStep floor(PricingStep step, int index, String at, Set<String> assigned) {
            boolean fromPack = step.source() != null;
            if (fromPack == (step.minimum() != null)) {
                add(at, "Un plancher a soit un minimum, soit la source " + PricingStep.JURISDICTION_PACK + ".",
                        "A floor has either a minimum or the " + PricingStep.JURISDICTION_PACK + " source.");
                return null;
            }
            boolean ready = premiumReady(at, assigned);
            if (!fromPack) {
                return ready ? new CompiledStep.Floor(index, at, step.minimum().doubleValue()) : null;
            }
            CompiledTable table = packTable(at);
            return ready && table != null ? new CompiledStep.PackFloor(index, at, table) : null;
        }

        /** Table de tarif minimum RC du pack en vigueur pour la branche du produit, compilée pour ce produit. */
        CompiledTable packTable(String at) {
            JurisdictionPack pack = context.pack();
            if (pack == null) {
                add(at + "/source",
                        "Aucun pack juridictionnel " + context.jurisdiction() + " en vigueur au " + context.date()
                                + " : le tarif minimum RC ne peut pas être appliqué.",
                        "No " + context.jurisdiction() + " jurisdiction pack in force on " + context.date()
                                + ": the compulsory liability minimum cannot be applied.");
                return null;
            }
            Optional<JurisdictionPack.MotorLiabilityMinimum> minimum =
                    pack.motorLiabilityMinimum(context.lineOfBusiness());
            if (minimum.isEmpty()) {
                add(at,
                        "Le pack " + pack.id() + " ne fixe pas de tarif minimum RC pour la branche "
                                + context.lineOfBusiness() + ".",
                        "The " + pack.id() + " pack sets no compulsory liability minimum for the "
                                + context.lineOfBusiness() + " line.");
                return null;
            }
            return table(decisionTable(minimum.get().table()), at, true);
        }

        static DecisionTable decisionTable(JurisdictionPack.RateTable table) {
            return new DecisionTable(
                    table.code(),
                    new LocalizedText(table.label().get("fr"), table.label().get("en")),
                    HitPolicy.valueOf(table.hitPolicy()),
                    table.inputs(),
                    table.rows().stream().map(row -> new TableRow(row.when(), row.result())).toList(),
                    table.defaultResult());
        }

        boolean premiumReady(String at, Set<String> assigned) {
            if (assigned.contains(PREMIUM)) {
                return true;
            }
            add(at,
                    "Cette étape agit sur premium, qui n'est pas encore calculée : placez-la après l'étape qui la"
                            + " calcule.",
                    "This step acts on premium, which is not computed yet: move it after the step that computes it.");
            return false;
        }

        /** Vérifie {@code into} et le déclare pour les étapes suivantes, même quand l'étape est fautive. */
        boolean into(PricingStep step, String at, Set<String> assigned) {
            if (step.into() == null) {
                required(at + "/into", step.type().name());
                return false;
            }
            if (variables.containsKey(step.into()) || (RESERVED.contains(step.into()) && !PREMIUM.equals(step.into()))) {
                add(at + "/into",
                        "« " + step.into() + " » est déjà une variable tarifaire ou un nom réservé : choisissez un"
                                + " autre nom.",
                        "\"" + step.into() + "\" is already a pricing variable or a reserved name: choose another"
                                + " name.");
                return false;
            }
            assigned.add(step.into());
            return true;
        }

        void required(String pointer, String type) {
            add(pointer, "Champ obligatoire pour une étape " + type + ".", "Required field for a " + type + " step.");
        }

        CelRuntime.Program program(String expression, Set<String> assigned, String pointer, boolean condition) {
            var builder = CelFactory.standardCelBuilder().setOptions(OPTIONS);
            variables.values().forEach(variable -> builder.addVar(variable.code(), celType(variable.type())));
            assigned.forEach(name -> builder.addVar(name, SimpleType.DOUBLE));
            Cel cel = builder.build();
            CelAbstractSyntaxTree ast;
            try {
                ast = cel.compile(expression).getAst();
            } catch (CelValidationException e) {
                CelIssue issue = e.getErrors().getFirst();
                int column = issue.getSourceLocation().getColumn() + 1;
                String message = issue.getMessage();
                boolean mixed = message.contains("no matching overload") && message.contains("int")
                        && message.contains("double");
                add(pointer,
                        "Expression invalide (colonne " + column + ") : " + message + "."
                                + (mixed ? " Écrivez les nombres avec un point décimal, par exemple 2.0 au lieu de 2." : ""),
                        "Invalid expression (column " + column + "): " + message + "."
                                + (mixed ? " Write numbers with a decimal point, for example 2.0 instead of 2." : ""));
                return null;
            }
            CelType type = ast.getResultType();
            boolean expected = condition
                    ? type.equals(SimpleType.BOOL)
                    : type.equals(SimpleType.DOUBLE) || type.equals(SimpleType.INT) || type.equals(SimpleType.UINT);
            if (!expected) {
                add(pointer,
                        (condition ? "La condition doit être vraie ou fausse (bool)" : "L'expression doit donner un nombre")
                                + " ; elle donne " + type.name() + ".",
                        (condition ? "The condition must be true or false (bool)" : "The expression must yield a number")
                                + "; it yields " + type.name() + ".");
                return null;
            }
            try {
                return cel.createProgram(ast);
            } catch (CelEvaluationException e) {
                add(pointer, "Expression non exécutable : " + e.getMessage(), "Expression cannot run: " + e.getMessage());
                return null;
            }
        }

        static CelType celType(VariableType type) {
            return switch (type) {
                case NUMBER -> SimpleType.DOUBLE;
                case TEXT -> SimpleType.STRING;
                case BOOLEAN -> SimpleType.BOOL;
            };
        }
    }
}
