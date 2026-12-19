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
import java.util.List;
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
    static final int MAX_LABEL = 200;
    static final int MAX_DESCRIPTION = 2000;
    static final int MAX_REFERENCE = 40;

    private static final Pattern CODE = Pattern.compile("^[A-Z][A-Z0-9_]{0,39}$");
    private static final Pattern DECIMAL = Pattern.compile("^[0-9]{1,18}(\\.[0-9]{1,6})?$");

    private static final Set<String> ROOT_FIELDS = Set.of("name", "description", "coverages", "plans");
    private static final Set<String> COVERAGE_FIELDS = Set.of(
            "code", "name", "nature", "mandatoryByLaw", "taxCategory", "regulatoryCode", "limits", "deductibles");
    private static final Set<String> PLAN_FIELDS = Set.of("code", "name", "coverages");
    private static final Set<String> PLAN_COVERAGE_FIELDS = Set.of("coverageCode", "inclusion");
    private static final Set<String> LIMIT_FIELDS = Set.of("basis", "type", "amount", "percentage");
    private static final Set<String> DEDUCTIBLE_FIELDS = Set.of("type", "amount", "percentage", "minimum", "maximum");
    private static final Set<String> TEXT_FIELDS = Set.of("fr", "en");
    private static final Set<String> MONEY_FIELDS = Set.of("amount", "currency");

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
        return root;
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
            return new ProductDefinition(name, description, coverages, plans);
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
                    list(node, "deductibles", pointer, MAX_DEDUCTIBLES, this::deductible));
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
