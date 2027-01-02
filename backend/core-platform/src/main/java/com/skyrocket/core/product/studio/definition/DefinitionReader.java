package com.skyrocket.core.product.studio.definition;

import com.skyrocket.core.product.LocalizedText;
import com.skyrocket.kernel.error.BusinessException;
import com.skyrocket.kernel.error.ErrorCode;
import com.skyrocket.kernel.error.FieldViolation;
import com.skyrocket.kernel.error.LocalizedMessage;
import com.skyrocket.kernel.money.CurrencyCode;
import com.skyrocket.kernel.money.Money;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.BiFunction;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.JsonNodeFactory;
import tools.jackson.databind.node.ObjectNode;

/**
 * Lecture et écriture de la forme JSON d'une {@link ProductDefinition}. La lecture vérifie la forme
 * (types, champs connus, valeurs d'énumération, formats, longueurs, nombre d'éléments) et signale toutes
 * les erreurs à la fois, chacune avec son pointeur JSON (RFC 6901). Le sens métier (références,
 * cohérence des montants, traductions) relève des contrôles automatiques, pour qu'un brouillon incomplet
 * puisse être enregistré.
 */
public final class DefinitionReader {

    static final int MAX_COVERAGES = 100;
    static final int MAX_PLANS = 20;
    static final int MAX_LIMITS = 10;
    static final int MAX_DEDUCTIBLES = 10;
    static final int MAX_COMMISSIONS = 8;
    static final int MAX_LABEL = 200;
    static final int MAX_DESCRIPTION = 2000;
    static final int MAX_REFERENCE = 40;
    static final int MAX_VARIABLES = 50;
    static final int MAX_VALUES = 50;
    static final int MAX_TABLES = 30;
    static final int MAX_TABLE_INPUTS = 8;
    static final int MAX_ROWS = 1000;
    static final int MAX_STEPS = 20;
    static final int MAX_FACTORS = 50;
    static final int MAX_TESTS = 200;
    static final int MAX_PROPERTIES = 20;
    static final int MAX_PROPERTY_VALUES = 50;
    static final int MAX_EXPRESSION = 1000;
    static final int MAX_RULES = 50;
    static final int MAX_RULE_MESSAGE = 500;
    static final int MAX_QUESTIONNAIRE_STEPS = 20;
    static final int MAX_QUESTIONS = 100;
    static final int MAX_OPTIONS = 50;
    static final int MAX_CONDITIONS = 10;
    static final int MAX_HELP = 500;
    static final int MAX_OPTION_VALUE = 100;
    static final int MAX_TEXT_ANSWER = 1000;

    static final Pattern CODE = Pattern.compile("^[A-Z][A-Z0-9_]{0,39}$");
    static final Pattern DECIMAL = Pattern.compile("^[0-9]{1,18}(\\.[0-9]{1,6})?$");
    static final Pattern SIGNED_DECIMAL = Pattern.compile("^-?[0-9]{1,18}(\\.[0-9]{1,6})?$");
    static final Pattern IDENTIFIER = Pattern.compile("^[a-z][A-Za-z0-9]{0,39}$");
    private static final BigDecimal HUNDRED = BigDecimal.valueOf(100);

    private static final Set<String> ROOT_FIELDS =
            Set.of("name", "description", "coverages", "plans", "pricing", "questionnaire");
    private static final Set<String> QUESTIONNAIRE_FIELDS = Set.of("steps", "questions");
    private static final Set<String> QUESTIONNAIRE_STEP_FIELDS = Set.of("code", "title", "purpose");
    private static final Set<String> QUESTION_FIELDS = Set.of("code", "step", "type", "label", "help", "required",
            "contractual", "variable", "options", "minimum", "maximum", "maxLength", "showIf");
    private static final Set<String> OPTION_FIELDS = Set.of("value", "label");
    private static final Set<String> CONDITION_FIELDS = Set.of("question", "values", "minimum", "maximum");
    private static final Set<String> COVERAGE_FIELDS = Set.of(
            "code", "name", "nature", "mandatoryByLaw", "taxCategory", "regulatoryCode", "limits", "deductibles",
            "commissions");
    private static final Set<String> COMMISSION_FIELDS = Set.of("channel", "percent");
    private static final Set<String> PLAN_FIELDS = Set.of("code", "name", "coverages");
    private static final Set<String> PLAN_COVERAGE_FIELDS = Set.of("coverageCode", "inclusion");
    private static final Set<String> LIMIT_FIELDS = Set.of("basis", "type", "amount", "percentage");
    private static final Set<String> DEDUCTIBLE_FIELDS = Set.of("type", "amount", "percentage", "minimum", "maximum");
    private static final Set<String> TEXT_FIELDS = Set.of("fr", "en");
    private static final Set<String> MONEY_FIELDS = Set.of("amount", "currency");
    private static final Set<String> PRICING_FIELDS =
            Set.of("variables", "tables", "coverages", "tests", "term", "instalments", "properties", "rules");
    private static final Set<String> RULE_FIELDS = Set.of("code", "effect", "condition", "message", "level");
    private static final Set<String> PROPERTY_FIELDS =
            Set.of("code", "label", "test", "variable", "values", "target", "direction");
    private static final Set<String> TERM_FIELDS = Set.of("variable");
    private static final Set<String> INSTALMENTS_FIELDS = Set.of("variable", "options");
    private static final Set<String> INSTALMENT_OPTION_FIELDS = Set.of("value", "months", "loading");
    private static final Set<String> VARIABLE_FIELDS = Set.of("code", "label", "type", "values", "minimum", "maximum");
    private static final Set<String> TABLE_FIELDS = Set.of("code", "label", "hitPolicy", "inputs", "rows", "default");
    private static final Set<String> ROW_FIELDS = Set.of("when", "result");
    private static final Set<String> COVERAGE_PRICING_FIELDS = Set.of("coverage", "steps");
    private static final Set<String> STEP_FIELDS =
            Set.of("type", "table", "into", "expression", "factors", "minimum", "source", "variable");
    private static final Set<String> FACTOR_FIELDS = Set.of("code", "when", "factor");
    private static final Set<String> TEST_FIELDS =
            Set.of("code", "label", "plan", "options", "inputs", "expected", "tolerance");
    private static final Set<String> EXPECTED_FIELDS = Set.of("coverages", "total", "invoiceTotal");

    private static final JsonNodeFactory NODES = JsonNodeFactory.instance;

    private DefinitionReader() {}

    /**
     * @throws BusinessException {@code VALIDATION_FAILED}, avec une violation par erreur de forme
     */
    public static ProductDefinition read(JsonNode json) {
        Reading reading = new Reading();
        ProductDefinition definition = reading.definition(json);
        if (!reading.violations.isEmpty()) {
            int count = reading.violations.size();
            throw new BusinessException(
                    ErrorCode.VALIDATION_FAILED,
                    LocalizedMessage.of(
                            "La définition du produit est mal formée (" + count + " erreur(s)) : voir errors.",
                            "The product definition is malformed (" + count + " error(s)): see errors."),
                    reading.violations,
                    List.of());
        }
        return definition;
    }

    /** Forme JSON de la définition ; les champs absents ne sont pas écrits, les listes toujours. */
    public static ObjectNode write(ProductDefinition definition) {
        ObjectNode root = NODES.objectNode();
        root.set("name", text(definition.name()));
        if (definition.description() != null) {
            root.set("description", text(definition.description()));
        }
        ArrayNode coverages = root.putArray("coverages");
        for (Coverage coverage : definition.coverages()) {
            ObjectNode node = coverages.addObject();
            node.put("code", coverage.code());
            node.set("name", text(coverage.name()));
            node.put("nature", coverage.nature().name());
            node.put("mandatoryByLaw", coverage.mandatoryByLaw());
            putIfPresent(node, "taxCategory", coverage.taxCategory());
            putIfPresent(node, "regulatoryCode", coverage.regulatoryCode());
            ArrayNode limits = node.putArray("limits");
            for (Limit limit : coverage.limits()) {
                ObjectNode item = limits.addObject();
                item.put("basis", limit.basis().name());
                item.put("type", limit.type().name());
                putIfPresent(item, "amount", limit.amount());
                putIfPresent(item, "percentage", limit.percentage());
            }
            ArrayNode deductibles = node.putArray("deductibles");
            for (Deductible deductible : coverage.deductibles()) {
                ObjectNode item = deductibles.addObject();
                item.put("type", deductible.type().name());
                putIfPresent(item, "amount", deductible.amount());
                putIfPresent(item, "percentage", deductible.percentage());
                putIfPresent(item, "minimum", deductible.minimum());
                putIfPresent(item, "maximum", deductible.maximum());
            }
            if (!coverage.commissions().isEmpty()) {
                ArrayNode commissions = node.putArray("commissions");
                for (CommissionRate rate : coverage.commissions()) {
                    ObjectNode item = commissions.addObject();
                    item.put("channel", rate.channel().name());
                    putIfPresent(item, "percent", rate.percent());
                }
            }
        }
        ArrayNode plans = root.putArray("plans");
        for (Plan plan : definition.plans()) {
            ObjectNode node = plans.addObject();
            node.put("code", plan.code());
            node.set("name", text(plan.name()));
            ArrayNode items = node.putArray("coverages");
            for (PlanCoverage item : plan.coverages()) {
                items.addObject().put("coverageCode", item.coverageCode()).put("inclusion", item.inclusion().name());
            }
        }
        if (definition.pricing() != null) {
            root.set("pricing", pricing(definition.pricing()));
        }
        if (definition.questionnaire() != null) {
            root.set("questionnaire", questionnaire(definition.questionnaire()));
        }
        return root;
    }

    /** Forme JSON du questionnaire ; aide, variable, bornes, longueur, options et conditions absentes ne s'écrivent pas. */
    private static ObjectNode questionnaire(Questionnaire questionnaire) {
        ObjectNode root = NODES.objectNode();
        ArrayNode steps = root.putArray("steps");
        for (QuestionnaireStep step : questionnaire.steps()) {
            ObjectNode node = steps.addObject().put("code", step.code());
            node.set("title", text(step.title()));
            node.put("purpose", step.purpose().name());
        }
        ArrayNode questions = root.putArray("questions");
        for (Question question : questionnaire.questions()) {
            ObjectNode node = questions.addObject()
                    .put("code", question.code())
                    .put("step", question.step())
                    .put("type", question.type().name());
            node.set("label", text(question.label()));
            if (question.help() != null) {
                node.set("help", text(question.help()));
            }
            node.put("required", question.required()).put("contractual", question.contractual());
            putIfPresent(node, "variable", question.variable());
            if (!question.options().isEmpty()) {
                ArrayNode options = node.putArray("options");
                for (QuestionOption option : question.options()) {
                    options.addObject().put("value", option.value()).set("label", text(option.label()));
                }
            }
            putIfPresent(node, "minimum", question.minimum());
            putIfPresent(node, "maximum", question.maximum());
            if (question.maxLength() != null) {
                node.put("maxLength", question.maxLength());
            }
            if (!question.showIf().isEmpty()) {
                ArrayNode conditions = node.putArray("showIf");
                for (QuestionCondition condition : question.showIf()) {
                    ObjectNode item = conditions.addObject().put("question", condition.question());
                    if (condition.values() != null) {
                        ArrayNode values = item.putArray("values");
                        condition.values().forEach(values::add);
                    }
                    putIfPresent(item, "minimum", condition.minimum());
                    putIfPresent(item, "maximum", condition.maximum());
                }
            }
        }
        return root;
    }

    /** Forme JSON du modèle tarifaire ; les listes facultatives vides et la tolérance nulle ne sont pas écrites. */
    private static ObjectNode pricing(PricingModel model) {
        ObjectNode root = NODES.objectNode();
        ArrayNode variables = root.putArray("variables");
        for (PricingVariable variable : model.variables()) {
            ObjectNode node = variables.addObject();
            node.put("code", variable.code());
            node.set("label", text(variable.label()));
            node.put("type", variable.type().name());
            putIfNotEmpty(node, "values", variable.values());
            putIfPresent(node, "minimum", variable.minimum());
            putIfPresent(node, "maximum", variable.maximum());
        }
        ArrayNode tables = root.putArray("tables");
        for (DecisionTable table : model.tables()) {
            ObjectNode node = tables.addObject();
            node.put("code", table.code());
            if (table.label() != null) {
                node.set("label", text(table.label()));
            }
            node.put("hitPolicy", table.hitPolicy().name());
            ArrayNode inputs = node.putArray("inputs");
            table.inputs().forEach(inputs::add);
            ArrayNode rows = node.putArray("rows");
            for (TableRow row : table.rows()) {
                ObjectNode item = rows.addObject();
                ArrayNode when = item.putArray("when");
                row.when().forEach(when::add);
                item.put("result", row.result().toPlainString());
            }
            putIfPresent(node, "default", table.defaultResult());
        }
        ArrayNode coverages = root.putArray("coverages");
        for (CoveragePricing coverage : model.coverages()) {
            ObjectNode node = coverages.addObject();
            node.put("coverage", coverage.coverage());
            ArrayNode steps = node.putArray("steps");
            for (PricingStep step : coverage.steps()) {
                ObjectNode item = steps.addObject();
                item.put("type", step.type().name());
                putIfPresent(item, "table", step.table());
                putIfPresent(item, "into", step.into());
                putIfPresent(item, "expression", step.expression());
                if (!step.factors().isEmpty()) {
                    ArrayNode factors = item.putArray("factors");
                    for (Factor factor : step.factors()) {
                        factors.addObject()
                                .put("code", factor.code())
                                .put("when", factor.when())
                                .put("factor", factor.factor().toPlainString());
                    }
                }
                putIfPresent(item, "minimum", step.minimum());
                putIfPresent(item, "source", step.source());
                putIfPresent(item, "variable", step.variable());
            }
        }
        ArrayNode tests = root.putArray("tests");
        for (PricingTest test : model.tests()) {
            ObjectNode node = tests.addObject();
            node.put("code", test.code());
            if (test.label() != null) {
                node.set("label", text(test.label()));
            }
            node.put("plan", test.plan());
            putIfNotEmpty(node, "options", test.options());
            ObjectNode inputs = node.putObject("inputs");
            test.inputs().forEach((name, value) -> inputs.set(name, value.deepCopy()));
            ObjectNode expected = node.putObject("expected");
            ObjectNode expectedCoverages = expected.putObject("coverages");
            test.expectedCoverages().forEach((code, amount) -> expectedCoverages.put(code, amount.toPlainString()));
            expected.put("total", test.expectedTotal().toPlainString());
            putIfPresent(expected, "invoiceTotal", test.expectedInvoiceTotal());
            if (test.tolerance().signum() != 0) {
                node.put("tolerance", test.tolerance().toPlainString());
            }
        }
        if (!model.properties().isEmpty()) {
            ArrayNode properties = root.putArray("properties");
            for (PricingProperty property : model.properties()) {
                ObjectNode node = properties.addObject();
                node.put("code", property.code());
                if (property.label() != null) {
                    node.set("label", text(property.label()));
                }
                node.put("test", property.test());
                node.put("variable", property.variable());
                ArrayNode values = node.putArray("values");
                property.values().forEach(values::add);
                node.put("target", property.target());
                node.put("direction", property.direction().name());
            }
        }
        if (!model.rules().isEmpty()) {
            ArrayNode rules = root.putArray("rules");
            for (PricingRule rule : model.rules()) {
                ObjectNode node = rules.addObject();
                node.put("code", rule.code());
                node.put("effect", rule.effect().name());
                node.put("condition", rule.condition());
                node.set("message", text(rule.message()));
                if (rule.level() != null) {
                    node.put("level", rule.level());
                }
            }
        }
        if (model.term() != null) {
            root.putObject("term").put("variable", model.term().variable());
        }
        if (model.instalments() != null) {
            ObjectNode instalments = root.putObject("instalments");
            instalments.put("variable", model.instalments().variable());
            ArrayNode options = instalments.putArray("options");
            for (InstalmentPlan.Option option : model.instalments().options()) {
                options.addObject()
                        .put("value", option.value())
                        .put("months", option.months())
                        .put("loading", option.loading().toPlainString());
            }
        }
        return root;
    }

    private static void putIfNotEmpty(ObjectNode node, String field, List<String> values) {
        if (!values.isEmpty()) {
            ArrayNode array = node.putArray(field);
            values.forEach(array::add);
        }
    }

    private static ObjectNode text(LocalizedText text) {
        ObjectNode node = NODES.objectNode().put("fr", text.fr());
        if (text.en() != null) {
            node.put("en", text.en());
        }
        return node;
    }

    private static void putIfPresent(ObjectNode node, String field, String value) {
        if (value != null) {
            node.put(field, value);
        }
    }

    private static void putIfPresent(ObjectNode node, String field, BigDecimal value) {
        if (value != null) {
            node.put(field, value.toPlainString());
        }
    }

    private static void putIfPresent(ObjectNode node, String field, Money value) {
        if (value != null) {
            node.putObject(field).put("amount", value.amountAsString()).put("currency", value.currency().name());
        }
    }

    /** Pointeur JSON d'un champ ou d'un élément, échappé selon RFC 6901. */
    static String child(String pointer, Object name) {
        return pointer + "/" + name.toString().replace("~", "~0").replace("/", "~1");
    }

    /** Une lecture : accumule les violations, rend des objets partiels quand la forme est fausse. */
    private static final class Reading {

        final List<FieldViolation> violations = new ArrayList<>();

        ProductDefinition definition(JsonNode json) {
            ObjectNode root = object(json, "", ROOT_FIELDS);
            if (root == null) {
                return null;
            }
            LocalizedText name = text(root, "name", "", MAX_LABEL, true);
            LocalizedText description = text(root, "description", "", MAX_DESCRIPTION, false);
            List<Coverage> coverages = list(root, "coverages", "", MAX_COVERAGES, this::coverage);
            List<Plan> plans = list(root, "plans", "", MAX_PLANS, this::plan);
            JsonNode pricing = root.get("pricing");
            PricingModel model = pricing == null || pricing.isNull() ? null : pricing(pricing, "/pricing");
            JsonNode questionnaire = root.get("questionnaire");
            Questionnaire questions = questionnaire == null || questionnaire.isNull()
                    ? null
                    : questionnaire(questionnaire, "/questionnaire");
            return new ProductDefinition(name, description, coverages, plans, model, questions);
        }

        /** Questionnaire : étapes et questions ; le sens (références, liaisons, conditions) relève du contrôle n°8. */
        Questionnaire questionnaire(JsonNode json, String pointer) {
            ObjectNode node = object(json, pointer, QUESTIONNAIRE_FIELDS);
            if (node == null) {
                return null;
            }
            return new Questionnaire(
                    list(node, "steps", pointer, MAX_QUESTIONNAIRE_STEPS, this::questionnaireStep),
                    list(node, "questions", pointer, MAX_QUESTIONS, this::question));
        }

        QuestionnaireStep questionnaireStep(JsonNode json, String pointer) {
            ObjectNode node = object(json, pointer, QUESTIONNAIRE_STEP_FIELDS);
            if (node == null) {
                return null;
            }
            String code = code(node, "code", pointer);
            LocalizedText title = text(node, "title", pointer, MAX_LABEL, true);
            StepPurpose purpose = enumeration(node, "purpose", pointer, StepPurpose.class);
            return code == null || title == null || purpose == null ? null : new QuestionnaireStep(code, title, purpose);
        }

        Question question(JsonNode json, String pointer) {
            ObjectNode node = object(json, pointer, QUESTION_FIELDS);
            if (node == null) {
                return null;
            }
            String code = identifier(node, "code", pointer, true);
            String step = code(node, "step", pointer);
            QuestionType type = enumeration(node, "type", pointer, QuestionType.class);
            LocalizedText label = text(node, "label", pointer, MAX_LABEL, true);
            LocalizedText help = text(node, "help", pointer, MAX_HELP, false);
            boolean required = bool(node, "required", pointer);
            boolean contractual = bool(node, "contractual", pointer);
            String variable = identifier(node, "variable", pointer, false);
            List<QuestionOption> options = list(node, "options", pointer, MAX_OPTIONS, this::option);
            BigDecimal minimum = signedDecimal(node, "minimum", pointer, false);
            BigDecimal maximum = signedDecimal(node, "maximum", pointer, false);
            Integer maxLength = null;
            JsonNode length = node.get("maxLength");
            if (length != null && !length.isNull()) {
                if (!length.isIntegralNumber() || !length.canConvertToInt()
                        || length.intValue() < 1 || length.intValue() > MAX_TEXT_ANSWER) {
                    violation(child(pointer, "maxLength"), "OUT_OF_RANGE",
                            "Nombre entier de 1 à " + MAX_TEXT_ANSWER + " attendu.",
                            "Whole number from 1 to " + MAX_TEXT_ANSWER + " expected.");
                } else {
                    maxLength = length.intValue();
                }
            }
            List<QuestionCondition> showIf = list(node, "showIf", pointer, MAX_CONDITIONS, this::condition);
            if (code == null || step == null || type == null || label == null) {
                return null;
            }
            return new Question(code, step, type, label, help, required, contractual, variable, options, minimum,
                    maximum, maxLength, showIf);
        }

        QuestionOption option(JsonNode json, String pointer) {
            ObjectNode node = object(json, pointer, OPTION_FIELDS);
            if (node == null) {
                return null;
            }
            String value = string(node, "value", pointer, MAX_OPTION_VALUE, true);
            LocalizedText label = text(node, "label", pointer, MAX_LABEL, true);
            return value == null || label == null ? null : new QuestionOption(value, label);
        }

        /** Condition d'affichage : question visée, valeurs (oui ou non, textes) ou bornes décimales. */
        QuestionCondition condition(JsonNode json, String pointer) {
            ObjectNode node = object(json, pointer, CONDITION_FIELDS);
            if (node == null) {
                return null;
            }
            String question = identifier(node, "question", pointer, true);
            List<JsonNode> values = null;
            if (node.get("values") != null && !node.get("values").isNull()) {
                values = list(node, "values", pointer, MAX_OPTIONS, (value, at) -> {
                    if (value.isBoolean() || (value.isString() && value.asString().length() <= MAX_OPTION_VALUE)) {
                        return value;
                    }
                    violation(at, "INVALID_TYPE",
                            "Booléen ou texte (" + MAX_OPTION_VALUE + " caractères au plus) attendu.",
                            "Boolean or string (" + MAX_OPTION_VALUE + " characters at most) expected.");
                    return null;
                });
            }
            BigDecimal minimum = signedDecimal(node, "minimum", pointer, false);
            BigDecimal maximum = signedDecimal(node, "maximum", pointer, false);
            return question == null ? null : new QuestionCondition(question, values, minimum, maximum);
        }

        PricingModel pricing(JsonNode json, String pointer) {
            ObjectNode node = object(json, pointer, PRICING_FIELDS);
            if (node == null) {
                return null;
            }
            return new PricingModel(
                    list(node, "variables", pointer, MAX_VARIABLES, this::variable),
                    list(node, "tables", pointer, MAX_TABLES, this::table),
                    list(node, "coverages", pointer, MAX_COVERAGES, this::coveragePricing),
                    list(node, "tests", pointer, MAX_TESTS, this::test),
                    term(node.get("term"), child(pointer, "term")),
                    instalments(node.get("instalments"), child(pointer, "instalments")),
                    list(node, "properties", pointer, MAX_PROPERTIES, this::property),
                    list(node, "rules", pointer, MAX_RULES, this::rule));
        }

        /** Règle de souscription : code, effet, condition et message obligatoires ; niveau entier facultatif. */
        PricingRule rule(JsonNode json, String pointer) {
            ObjectNode node = object(json, pointer, RULE_FIELDS);
            if (node == null) {
                return null;
            }
            String code = code(node, "code", pointer);
            RuleEffect effect = enumeration(node, "effect", pointer, RuleEffect.class);
            String condition = string(node, "condition", pointer, MAX_EXPRESSION, true);
            LocalizedText message = text(node, "message", pointer, MAX_RULE_MESSAGE, true);
            Integer level = null;
            JsonNode value = node.get("level");
            if (value != null && !value.isNull()) {
                if (!value.isIntegralNumber() || !value.canConvertToInt()) {
                    violation(child(pointer, "level"), "INVALID_TYPE", "Nombre entier attendu.", "Whole number expected.");
                } else {
                    level = value.intValue();
                }
            }
            if (code == null || effect == null || condition == null || message == null) {
                return null;
            }
            return new PricingRule(code, effect, condition, message, level);
        }

        PricingTerm term(JsonNode json, String pointer) {
            if (json == null || json.isNull()) {
                return null;
            }
            ObjectNode node = object(json, pointer, TERM_FIELDS);
            if (node == null) {
                return null;
            }
            String variable = identifier(node, "variable", pointer, true);
            return variable == null ? null : new PricingTerm(variable);
        }

        InstalmentPlan instalments(JsonNode json, String pointer) {
            if (json == null || json.isNull()) {
                return null;
            }
            ObjectNode node = object(json, pointer, INSTALMENTS_FIELDS);
            if (node == null) {
                return null;
            }
            String variable = identifier(node, "variable", pointer, true);
            JsonNode options = node.get("options");
            if (options == null || options.isNull() || (options.isArray() && options.isEmpty())) {
                violation(child(pointer, "options"), "REQUIRED",
                        "Au moins une option de fractionnement.", "At least one instalment option.");
                return null;
            }
            List<InstalmentPlan.Option> read =
                    list(node, "options", pointer, InstalmentPlan.MAX_OPTIONS, this::instalmentOption);
            return variable == null ? null : new InstalmentPlan(variable, read);
        }

        InstalmentPlan.Option instalmentOption(JsonNode json, String pointer) {
            ObjectNode node = object(json, pointer, INSTALMENT_OPTION_FIELDS);
            if (node == null) {
                return null;
            }
            String value = string(node, "value", pointer, MAX_LABEL, true);
            Integer months = period(node, pointer);
            BigDecimal loading = signedDecimal(node, "loading", pointer, true);
            if (loading != null && (loading.signum() < 0 || loading.compareTo(HUNDRED) > 0)) {
                violation(child(pointer, "loading"), "OUT_OF_RANGE",
                        "Majoration en pourcentage attendue, de 0 à 100.",
                        "Loading expected as a percentage, from 0 to 100.");
                loading = null;
            }
            return value == null || months == null || loading == null
                    ? null
                    : new InstalmentPlan.Option(value, months, loading);
        }

        /** Période d'une option de fractionnement : nombre entier de mois qui divise une année. */
        Integer period(ObjectNode node, String pointer) {
            JsonNode value = node.get("months");
            String at = child(pointer, "months");
            if (value == null || value.isNull()) {
                violation(at, "REQUIRED", "Champ obligatoire.", "Required field.");
                return null;
            }
            if (!value.isIntegralNumber()) {
                violation(at, "INVALID_TYPE", "Nombre entier de mois attendu.", "Whole number of months expected.");
                return null;
            }
            String allowed = "1, 2, 3, 4, 6, 12";
            if (!value.canConvertToInt() || !InstalmentPlan.PERIODS.contains(value.intValue())) {
                violation(at, "INVALID_VALUE",
                        "Période en mois parmi " + allowed + " : elle doit diviser une année.",
                        "Period in months among " + allowed + ": it must divide a year.");
                return null;
            }
            return value.intValue();
        }

        PricingVariable variable(JsonNode json, String pointer) {
            ObjectNode node = object(json, pointer, VARIABLE_FIELDS);
            if (node == null) {
                return null;
            }
            return new PricingVariable(
                    identifier(node, "code", pointer, true),
                    text(node, "label", pointer, MAX_LABEL, true),
                    enumeration(node, "type", pointer, VariableType.class),
                    strings(node, "values", pointer, MAX_VALUES, MAX_LABEL),
                    signedDecimal(node, "minimum", pointer, false),
                    signedDecimal(node, "maximum", pointer, false));
        }

        DecisionTable table(JsonNode json, String pointer) {
            ObjectNode node = object(json, pointer, TABLE_FIELDS);
            if (node == null) {
                return null;
            }
            return new DecisionTable(
                    code(node, "code", pointer),
                    text(node, "label", pointer, MAX_LABEL, false),
                    enumeration(node, "hitPolicy", pointer, HitPolicy.class),
                    strings(node, "inputs", pointer, MAX_TABLE_INPUTS, MAX_REFERENCE),
                    list(node, "rows", pointer, MAX_ROWS, this::row),
                    signedDecimal(node, "default", pointer, false));
        }

        TableRow row(JsonNode json, String pointer) {
            ObjectNode node = object(json, pointer, ROW_FIELDS);
            if (node == null) {
                return null;
            }
            return new TableRow(
                    strings(node, "when", pointer, MAX_TABLE_INPUTS, MAX_EXPRESSION),
                    signedDecimal(node, "result", pointer, true));
        }

        CoveragePricing coveragePricing(JsonNode json, String pointer) {
            ObjectNode node = object(json, pointer, COVERAGE_PRICING_FIELDS);
            if (node == null) {
                return null;
            }
            return new CoveragePricing(
                    code(node, "coverage", pointer), list(node, "steps", pointer, MAX_STEPS, this::step));
        }

        PricingStep step(JsonNode json, String pointer) {
            ObjectNode node = object(json, pointer, STEP_FIELDS);
            if (node == null) {
                return null;
            }
            JsonNode table = node.get("table");
            StepType type = enumeration(node, "type", pointer, StepType.class);
            if (type == StepType.INSTALMENT) {
                violation(child(pointer, "type"), "INVALID_VALUE",
                        "INSTALMENT n'est pas une étape : déclarez le fractionnement dans pricing.instalments.",
                        "INSTALMENT is not a step: declare instalments in pricing.instalments.");
                type = null;
            }
            return new PricingStep(
                    type,
                    table == null || table.isNull() ? null : code(node, "table", pointer),
                    identifier(node, "into", pointer, false),
                    string(node, "expression", pointer, MAX_EXPRESSION, false),
                    list(node, "factors", pointer, MAX_FACTORS, this::factor),
                    signedDecimal(node, "minimum", pointer, false),
                    oneOf(node, "source", pointer, List.of(PricingStep.JURISDICTION_PACK)),
                    identifier(node, "variable", pointer, false));
        }

        Factor factor(JsonNode json, String pointer) {
            ObjectNode node = object(json, pointer, FACTOR_FIELDS);
            if (node == null) {
                return null;
            }
            return new Factor(
                    code(node, "code", pointer),
                    string(node, "when", pointer, MAX_EXPRESSION, true),
                    signedDecimal(node, "factor", pointer, true));
        }

        PricingTest test(JsonNode json, String pointer) {
            ObjectNode node = object(json, pointer, TEST_FIELDS);
            if (node == null) {
                return null;
            }
            String code = code(node, "code", pointer);
            LocalizedText label = text(node, "label", pointer, MAX_LABEL, false);
            String plan = code(node, "plan", pointer);
            List<String> options = strings(node, "options", pointer, MAX_COVERAGES, MAX_REFERENCE);
            Map<String, JsonNode> inputs = inputs(node, pointer);
            Map<String, BigDecimal> expectedCoverages = Map.of();
            BigDecimal expectedTotal = null;
            BigDecimal expectedInvoiceTotal = null;
            ObjectNode expected = requiredObject(node, "expected", pointer, EXPECTED_FIELDS);
            if (expected != null) {
                String at = child(pointer, "expected");
                expectedCoverages = amounts(expected, "coverages", at);
                expectedTotal = signedDecimal(expected, "total", at, true);
                expectedInvoiceTotal = decimal(expected, "invoiceTotal", at);
            }
            BigDecimal tolerance = signedDecimal(node, "tolerance", pointer, false);
            if (code == null || plan == null || expectedTotal == null) {
                return null;
            }
            return new PricingTest(
                    code,
                    label,
                    plan,
                    options,
                    inputs,
                    expectedCoverages,
                    expectedTotal,
                    tolerance == null ? BigDecimal.ZERO : tolerance,
                    expectedInvoiceTotal);
        }

        /** Test de propriété : codes, variable, valeurs (nombres JSON), cible et sens ; le sens se vérifie à la compilation. */
        PricingProperty property(JsonNode json, String pointer) {
            ObjectNode node = object(json, pointer, PROPERTY_FIELDS);
            if (node == null) {
                return null;
            }
            String code = code(node, "code", pointer);
            LocalizedText label = text(node, "label", pointer, MAX_LABEL, false);
            String test = code(node, "test", pointer);
            String variable = identifier(node, "variable", pointer, true);
            List<BigDecimal> values = list(node, "values", pointer, MAX_PROPERTY_VALUES, (value, at) -> {
                if (!value.isNumber()) {
                    violation(at, "INVALID_TYPE", "Nombre JSON attendu.", "JSON number expected.");
                    return null;
                }
                BigDecimal number = value.decimalValue().stripTrailingZeros();
                return new BigDecimal(number.toPlainString());
            });
            String target = code(node, "target", pointer);
            PropertyDirection direction = enumeration(node, "direction", pointer, PropertyDirection.class);
            if (code == null || test == null || variable == null || target == null || direction == null) {
                return null;
            }
            return new PricingProperty(code, label, test, variable, values, target, direction);
        }

        /** Entrées d'un test : objet dont chaque valeur est un nombre, un texte ou un booléen. */
        Map<String, JsonNode> inputs(ObjectNode node, String pointer) {
            JsonNode value = node.get("inputs");
            String at = child(pointer, "inputs");
            if (value == null || value.isNull()) {
                return Map.of();
            }
            if (!(value instanceof ObjectNode object)) {
                violation(at, "INVALID_TYPE", "Objet JSON attendu.", "JSON object expected.");
                return Map.of();
            }
            if (object.size() > MAX_VARIABLES) {
                violation(at, "TOO_MANY", MAX_VARIABLES + " éléments au plus.", MAX_VARIABLES + " items at most.");
                return Map.of();
            }
            Map<String, JsonNode> inputs = new LinkedHashMap<>();
            for (var property : object.properties()) {
                JsonNode input = property.getValue();
                if (input.isNumber() || input.isBoolean() || (input.isString() && input.asString().length() <= MAX_LABEL)) {
                    inputs.put(property.getKey(), input);
                } else {
                    violation(
                            child(at, property.getKey()),
                            "INVALID_TYPE",
                            "Nombre, texte (" + MAX_LABEL + " caractères au plus) ou booléen attendu.",
                            "Number, string (" + MAX_LABEL + " characters at most) or boolean expected.");
                }
            }
            return inputs;
        }

        /** Primes attendues par garantie : objet dont chaque valeur est un nombre décimal en texte. */
        Map<String, BigDecimal> amounts(ObjectNode node, String field, String pointer) {
            JsonNode value = node.get(field);
            String at = child(pointer, field);
            if (value == null || value.isNull()) {
                return Map.of();
            }
            if (!(value instanceof ObjectNode object)) {
                violation(at, "INVALID_TYPE", "Objet JSON attendu.", "JSON object expected.");
                return Map.of();
            }
            if (object.size() > MAX_COVERAGES) {
                violation(at, "TOO_MANY", MAX_COVERAGES + " éléments au plus.", MAX_COVERAGES + " items at most.");
                return Map.of();
            }
            Map<String, BigDecimal> amounts = new LinkedHashMap<>();
            for (var property : object.properties()) {
                BigDecimal amount = signedDecimal(object, property.getKey(), at, true);
                if (amount != null) {
                    amounts.put(property.getKey(), amount);
                }
            }
            return amounts;
        }

        ObjectNode requiredObject(ObjectNode node, String field, String pointer, Set<String> allowed) {
            JsonNode value = node.get(field);
            if (value == null || value.isNull()) {
                violation(child(pointer, field), "REQUIRED", "Champ obligatoire.", "Required field.");
                return null;
            }
            return object(value, child(pointer, field), allowed);
        }

        /** Liste de textes ; absente = vide. */
        List<String> strings(ObjectNode node, String field, String pointer, int max, int maxLength) {
            return list(node, field, pointer, max, (json, at) -> {
                if (!json.isString()) {
                    violation(at, "INVALID_TYPE", "Texte attendu.", "String expected.");
                    return null;
                }
                if (json.asString().length() > maxLength) {
                    violation(at, "TOO_LONG", maxLength + " caractères au plus.", maxLength + " characters at most.");
                    return null;
                }
                return json.asString();
            });
        }

        String identifier(ObjectNode node, String field, String pointer, boolean required) {
            String identifier = string(node, field, pointer, Integer.MAX_VALUE, required);
            if (identifier != null && !IDENTIFIER.matcher(identifier).matches()) {
                violation(
                        child(pointer, field),
                        "INVALID_FORMAT",
                        "Identifiant attendu : une minuscule puis des lettres et des chiffres (par exemple"
                                + " puissanceFiscale), 40 caractères au plus.",
                        "Identifier expected: a lowercase letter then letters and digits (for example"
                                + " puissanceFiscale), 40 characters at most.");
                return null;
            }
            return identifier;
        }

        BigDecimal signedDecimal(ObjectNode node, String field, String pointer, boolean required) {
            String value = string(node, field, pointer, Integer.MAX_VALUE, required);
            if (value == null) {
                return null;
            }
            if (!SIGNED_DECIMAL.matcher(value).matches()) {
                violation(
                        child(pointer, field),
                        "INVALID_FORMAT",
                        "Nombre décimal attendu en texte, avec un point, par exemple \"10\", \"-2\" ou \"0.015\".",
                        "Decimal number expected as a string, with a dot, for example \"10\", \"-2\" or"
                                + " \"0.015\".");
                return null;
            }
            return new BigDecimal(value);
        }

        Coverage coverage(JsonNode json, String pointer) {
            ObjectNode node = object(json, pointer, COVERAGE_FIELDS);
            if (node == null) {
                return null;
            }
            return new Coverage(
                    code(node, "code", pointer),
                    text(node, "name", pointer, MAX_LABEL, true),
                    enumeration(node, "nature", pointer, CoverageNature.class),
                    bool(node, "mandatoryByLaw", pointer),
                    string(node, "taxCategory", pointer, MAX_REFERENCE, false),
                    string(node, "regulatoryCode", pointer, MAX_REFERENCE, false),
                    list(node, "limits", pointer, MAX_LIMITS, this::limit),
                    list(node, "deductibles", pointer, MAX_DEDUCTIBLES, this::deductible),
                    list(node, "commissions", pointer, MAX_COMMISSIONS, this::commission));
        }

        CommissionRate commission(JsonNode json, String pointer) {
            ObjectNode node = object(json, pointer, COMMISSION_FIELDS);
            if (node == null) {
                return null;
            }
            CommissionChannel channel = enumeration(node, "channel", pointer, CommissionChannel.class);
            BigDecimal percent = string(node, "percent", pointer, Integer.MAX_VALUE, true) == null
                    ? null
                    : decimal(node, "percent", pointer);
            return channel == null || percent == null ? null : new CommissionRate(channel, percent);
        }

        Limit limit(JsonNode json, String pointer) {
            ObjectNode node = object(json, pointer, LIMIT_FIELDS);
            if (node == null) {
                return null;
            }
            return new Limit(
                    enumeration(node, "basis", pointer, LimitBasis.class),
                    enumeration(node, "type", pointer, LimitType.class),
                    money(node, "amount", pointer),
                    decimal(node, "percentage", pointer));
        }

        Deductible deductible(JsonNode json, String pointer) {
            ObjectNode node = object(json, pointer, DEDUCTIBLE_FIELDS);
            if (node == null) {
                return null;
            }
            return new Deductible(
                    enumeration(node, "type", pointer, DeductibleType.class),
                    money(node, "amount", pointer),
                    decimal(node, "percentage", pointer),
                    money(node, "minimum", pointer),
                    money(node, "maximum", pointer));
        }

        Plan plan(JsonNode json, String pointer) {
            ObjectNode node = object(json, pointer, PLAN_FIELDS);
            if (node == null) {
                return null;
            }
            return new Plan(
                    code(node, "code", pointer),
                    text(node, "name", pointer, MAX_LABEL, true),
                    list(node, "coverages", pointer, MAX_COVERAGES, this::planCoverage));
        }

        PlanCoverage planCoverage(JsonNode json, String pointer) {
            ObjectNode node = object(json, pointer, PLAN_COVERAGE_FIELDS);
            if (node == null) {
                return null;
            }
            return new PlanCoverage(
                    code(node, "coverageCode", pointer), enumeration(node, "inclusion", pointer, Inclusion.class));
        }

        /** Objet attendu ; signale un type faux et chaque champ inconnu. */
        ObjectNode object(JsonNode json, String pointer, Set<String> allowed) {
            if (!(json instanceof ObjectNode node)) {
                violation(pointer, "INVALID_TYPE", "Objet JSON attendu.", "JSON object expected.");
                return null;
            }
            node.properties().stream()
                    .map(property -> property.getKey())
                    .filter(name -> !allowed.contains(name))
                    .sorted()
                    .forEach(name -> violation(
                            child(pointer, name),
                            "UNKNOWN_FIELD",
                            "Champ inconnu ; champs admis : " + sorted(allowed) + ".",
                            "Unknown field; allowed fields: " + sorted(allowed) + "."));
            return node;
        }

        <T> List<T> list(
                ObjectNode node, String field, String pointer, int max, BiFunction<JsonNode, String, T> element) {
            JsonNode value = node.get(field);
            String at = child(pointer, field);
            if (value == null || value.isNull()) {
                return List.of();
            }
            if (!value.isArray()) {
                violation(at, "INVALID_TYPE", "Liste attendue.", "Array expected.");
                return List.of();
            }
            if (value.size() > max) {
                violation(at, "TOO_MANY", max + " éléments au plus.", max + " items at most.");
                return List.of();
            }
            List<T> items = new ArrayList<>();
            for (int i = 0; i < value.size(); i++) {
                T item = element.apply(value.get(i), child(at, i));
                if (item != null) {
                    items.add(item);
                }
            }
            return items;
        }

        LocalizedText text(ObjectNode node, String field, String pointer, int maxLength, boolean required) {
            JsonNode value = node.get(field);
            String at = child(pointer, field);
            if (value == null || value.isNull()) {
                if (required) {
                    violation(at, "REQUIRED", "Champ obligatoire.", "Required field.");
                }
                return null;
            }
            ObjectNode text = object(value, at, TEXT_FIELDS);
            if (text == null) {
                return null;
            }
            String fr = string(text, "fr", at, maxLength, true);
            String en = string(text, "en", at, maxLength, false);
            return fr == null ? null : new LocalizedText(fr, en);
        }

        String string(ObjectNode node, String field, String pointer, int maxLength, boolean required) {
            JsonNode value = node.get(field);
            String at = child(pointer, field);
            if (value == null || value.isNull()) {
                if (required) {
                    violation(at, "REQUIRED", "Champ obligatoire.", "Required field.");
                }
                return null;
            }
            if (!value.isString()) {
                violation(at, "INVALID_TYPE", "Texte attendu.", "String expected.");
                return null;
            }
            String text = value.asString();
            if (text.length() > maxLength) {
                violation(at, "TOO_LONG", maxLength + " caractères au plus.", maxLength + " characters at most.");
                return null;
            }
            return text;
        }

        String code(ObjectNode node, String field, String pointer) {
            String code = string(node, field, pointer, Integer.MAX_VALUE, true);
            if (code != null && !CODE.matcher(code).matches()) {
                violation(
                        child(pointer, field),
                        "INVALID_FORMAT",
                        "Code attendu : majuscules, chiffres et « _ », commençant par une lettre, 40 caractères au plus.",
                        "Code expected: capital letters, digits and \"_\", starting with a letter, 40 characters at"
                                + " most.");
                return null;
            }
            return code;
        }

        <E extends Enum<E>> E enumeration(ObjectNode node, String field, String pointer, Class<E> type) {
            String value = string(node, field, pointer, Integer.MAX_VALUE, true);
            if (value == null) {
                return null;
            }
            for (E constant : type.getEnumConstants()) {
                if (constant.name().equals(value)) {
                    return constant;
                }
            }
            String allowed = Arrays.stream(type.getEnumConstants()).map(Enum::name).collect(Collectors.joining(", "));
            violation(
                    child(pointer, field),
                    "UNKNOWN_VALUE",
                    "Valeur inconnue ; valeurs admises : " + allowed + ".",
                    "Unknown value; allowed values: " + allowed + ".");
            return null;
        }

        /** Texte facultatif pris dans {@code allowed} ; une autre valeur est signalée {@code UNKNOWN_VALUE}. */
        String oneOf(ObjectNode node, String field, String pointer, List<String> allowed) {
            String value = string(node, field, pointer, Integer.MAX_VALUE, false);
            if (value == null || allowed.contains(value)) {
                return value;
            }
            String values = String.join(", ", allowed);
            violation(
                    child(pointer, field),
                    "UNKNOWN_VALUE",
                    "Valeur inconnue ; valeurs admises : " + values + ".",
                    "Unknown value; allowed values: " + values + ".");
            return null;
        }

        boolean bool(ObjectNode node, String field, String pointer) {
            JsonNode value = node.get(field);
            if (value == null || value.isNull()) {
                return false;
            }
            if (!value.isBoolean()) {
                violation(child(pointer, field), "INVALID_TYPE", "Booléen attendu.", "Boolean expected.");
                return false;
            }
            return value.booleanValue();
        }

        BigDecimal decimal(ObjectNode node, String field, String pointer) {
            String value = string(node, field, pointer, Integer.MAX_VALUE, false);
            if (value == null) {
                return null;
            }
            if (!DECIMAL.matcher(value).matches()) {
                violation(
                        child(pointer, field),
                        "INVALID_FORMAT",
                        "Nombre décimal positif attendu en texte, par exemple \"10\" ou \"12.5\".",
                        "Positive decimal number expected as a string, for example \"10\" or \"12.5\".");
                return null;
            }
            return new BigDecimal(value);
        }

        Money money(ObjectNode node, String field, String pointer) {
            JsonNode value = node.get(field);
            String at = child(pointer, field);
            if (value == null || value.isNull()) {
                return null;
            }
            ObjectNode money = object(value, at, MONEY_FIELDS);
            if (money == null) {
                return null;
            }
            BigDecimal amount = decimal(money, "amount", at);
            if (amount == null && money.get("amount") == null) {
                violation(child(at, "amount"), "REQUIRED", "Champ obligatoire.", "Required field.");
            }
            CurrencyCode currency = enumeration(money, "currency", at, CurrencyCode.class);
            return amount == null || currency == null ? null : new Money(amount, currency);
        }

        void violation(String pointer, String code, String fr, String en) {
            violations.add(new FieldViolation(pointer, code, LocalizedMessage.of(fr, en)));
        }

        static String sorted(Set<String> names) {
            return names.stream().sorted().collect(Collectors.joining(", "));
        }
    }
}
