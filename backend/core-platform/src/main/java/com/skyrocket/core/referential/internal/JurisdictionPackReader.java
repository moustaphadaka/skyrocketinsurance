package com.skyrocket.core.referential.internal;

import com.skyrocket.core.referential.JurisdictionPack;
import com.skyrocket.core.referential.JurisdictionPack.ClaimDeclaration;
import com.skyrocket.core.referential.JurisdictionPack.CommissionCap;
import com.skyrocket.core.referential.JurisdictionPack.FeeBand;
import com.skyrocket.core.referential.JurisdictionPack.FeeScale;
import com.skyrocket.core.referential.JurisdictionPack.MotorLiabilityMinimum;
import com.skyrocket.core.referential.JurisdictionPack.NonPayment;
import com.skyrocket.core.referential.JurisdictionPack.RateTable;
import com.skyrocket.core.referential.JurisdictionPack.RateTableRow;
import com.skyrocket.core.referential.JurisdictionPack.Tax;
import com.skyrocket.core.referential.JurisdictionPack.TaxCategory;
import com.skyrocket.kernel.money.CurrencyCode;
import com.skyrocket.kernel.money.RoundingRule;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.BiFunction;
import java.util.regex.Pattern;
import tools.jackson.databind.JsonNode;

/**
 * Lit un pack juridictionnel en JSON (fichiers de {@code jurisdiction-packs/}) et en vérifie la forme. Un pack
 * invalide n'est jamais à moitié chargé : toutes les violations sont réunies dans une seule exception, avec la
 * source et le pointeur JSON de chacune. La syntaxe des cellules des tables est vérifiée à la compilation du
 * modèle tarifaire qui les lit, contre les types de ses variables.
 */
public final class JurisdictionPackReader {

    static final Pattern JURISDICTION = Pattern.compile("^[A-Z]{2}$");
    static final Pattern VERSION = Pattern.compile("^[0-9]{4}\\.[0-9]{1,3}$");
    private static final Pattern REGIME = Pattern.compile("^[A-Z][A-Z0-9_]{1,59}$");
    private static final Pattern CODE = Pattern.compile("^[A-Z][A-Z0-9_]{1,39}$");
    private static final Pattern LINE_OF_BUSINESS = Pattern.compile("^[A-Z][A-Z_]{1,39}$");
    private static final Pattern TABLE_CODE = Pattern.compile("^[A-Z0-9][A-Z0-9_-]{1,39}$");
    private static final Pattern VARIABLE = Pattern.compile("^[a-z][A-Za-z0-9]{0,39}$");
    private static final Pattern DECIMAL = Pattern.compile("^[0-9]{1,18}(\\.[0-9]{1,6})?$");
    private static final int MAX_CELL = 1000;
    private static final BigDecimal HUNDRED = BigDecimal.valueOf(100);
    private static final Set<String> LANGUAGES = Set.of("fr", "en");
    private static final Set<String> ROUNDING_MODES = Set.of("HALF_UP", "UP", "DOWN");
    private static final Set<String> HIT_POLICIES = Set.of("UNIQUE", "FIRST");

    private static final Set<String> ROOT_FIELDS = Set.of(
            "jurisdiction", "version", "effectiveFrom", "label", "remark", "legalRegime", "currency",
            "invoiceRounding", "languages", "taxCategories", "taxes", "policyFees", "motorLiabilityMinimums",
            "nonPayment", "commissionCaps", "claimDeclaration");
    private static final Set<String> COMMISSION_CAP_FIELDS = Set.of("categories", "maxPercent");
    private static final Set<String> CLAIM_DECLARATION_FIELDS = Set.of("workingDays", "theftWorkingDays");
    private static final Set<String> NON_PAYMENT_FIELDS = Set.of(
            "formalNoticeAfterDays", "suspensionAfterDays", "cancellationAfterDays");
    private static final Set<String> TEXT_FIELDS = Set.of("fr", "en");
    private static final Set<String> ROUNDING_FIELDS = Set.of("increment", "mode");
    private static final Set<String> CATEGORY_FIELDS = Set.of("code", "label");
    private static final Set<String> TAX_FIELDS = Set.of("code", "label", "rate", "categories", "includeFees");
    private static final Set<String> SCALE_FIELDS = Set.of("linesOfBusiness", "bands");
    private static final Set<String> BAND_FIELDS = Set.of("upTo", "amount");
    private static final Set<String> MINIMUM_FIELDS = Set.of("linesOfBusiness", "table");
    private static final Set<String> TABLE_FIELDS = Set.of("code", "label", "hitPolicy", "inputs", "rows", "default");
    private static final Set<String> ROW_FIELDS = Set.of("when", "result");

    private JurisdictionPackReader() {}

    /**
     * @param source désignation du fichier lu, reprise dans les messages
     * @throws IllegalStateException si le pack est invalide, avec toutes ses violations
     */
    public static JurisdictionPack read(String source, JsonNode json) {
        Reading reading = new Reading();
        JurisdictionPack pack = reading.pack(json);
        if (!reading.violations.isEmpty()) {
            throw new IllegalStateException("Pack juridictionnel invalide (" + source + ") : "
                    + String.join(" ; ", reading.violations));
        }
        return pack;
    }

    private static final class Reading {

        final List<String> violations = new ArrayList<>();
        CurrencyCode currency;

        void add(String pointer, String message) {
            violations.add((pointer.isEmpty() ? "/" : pointer) + " " + message);
        }

        JurisdictionPack pack(JsonNode json) {
            if (json == null || !json.isObject()) {
                add("", "objet JSON attendu.");
                return null;
            }
            fields(json, "", ROOT_FIELDS);
            String jurisdiction = string(json, "", "jurisdiction", JURISDICTION, true);
            String version = string(json, "", "version", VERSION, true);
            LocalDate effectiveFrom = date(json, "/effectiveFrom");
            Map<String, String> label = text(json.get("label"), "/label", true);
            Map<String, String> remark = text(json.get("remark"), "/remark", false);
            String legalRegime = string(json, "", "legalRegime", REGIME, true);
            currency = currency(json.get("currency"));
            RoundingRule rounding = rounding(json.get("invoiceRounding"));
            List<String> languages = languages(json.get("languages"));
            List<TaxCategory> categories = list(json, "", "taxCategories", this::category);
            Set<String> categoryCodes = new HashSet<>();
            for (int i = 0; i < categories.size(); i++) {
                if (categories.get(i) != null && !categoryCodes.add(categories.get(i).code())) {
                    add("/taxCategories/" + i + "/code", "catégorie fiscale en double : " + categories.get(i).code() + ".");
                }
            }
            List<Tax> taxes = list(json, "", "taxes", (node, at) -> tax(node, at, categoryCodes));
            Set<String> taxCodes = new HashSet<>();
            for (int i = 0; i < taxes.size(); i++) {
                if (taxes.get(i) != null && !taxCodes.add(taxes.get(i).code())) {
                    add("/taxes/" + i + "/code", "taxe en double : " + taxes.get(i).code() + ".");
                }
            }
            Set<String> feeLines = new HashSet<>();
            List<FeeScale> fees = list(json, "", "policyFees", (node, at) -> scale(node, at, feeLines));
            Set<String> minimumLines = new HashSet<>();
            List<MotorLiabilityMinimum> minimums =
                    list(json, "", "motorLiabilityMinimums", (node, at) -> minimum(node, at, minimumLines));
            NonPayment nonPayment = nonPayment(json.get("nonPayment"));
            Set<String> cappedCategories = new HashSet<>();
            List<CommissionCap> caps =
                    list(json, "", "commissionCaps", (node, at) -> commissionCap(node, at, categoryCodes, cappedCategories));
            ClaimDeclaration declaration = claimDeclaration(json.get("claimDeclaration"));
            if (!violations.isEmpty()) {
                return null;
            }
            return new JurisdictionPack(
                    jurisdiction, version, effectiveFrom, label, remark, legalRegime, currency, rounding, languages,
                    categories, taxes, fees, minimums, nonPayment, caps, declaration);
        }

        NonPayment nonPayment(JsonNode node) {
            if (node == null || node.isNull()) {
                return null;
            }
            if (!object(node, "/nonPayment")) {
                return null;
            }
            fields(node, "/nonPayment", NON_PAYMENT_FIELDS);
            Integer notice = days(node, "formalNoticeAfterDays");
            Integer suspension = days(node, "suspensionAfterDays");
            Integer cancellation = days(node, "cancellationAfterDays");
            return notice == null || suspension == null || cancellation == null ? null
                    : new NonPayment(notice, suspension, cancellation);
        }

        ClaimDeclaration claimDeclaration(JsonNode node) {
            if (node == null || node.isNull() || !object(node, "/claimDeclaration")) {
                return null;
            }
            fields(node, "/claimDeclaration", CLAIM_DECLARATION_FIELDS);
            Integer working = workingDays(node, "workingDays");
            Integer theft = workingDays(node, "theftWorkingDays");
            return working == null || theft == null ? null : new ClaimDeclaration(working, theft);
        }

        Integer workingDays(JsonNode node, String field) {
            JsonNode value = node.get(field);
            String at = "/claimDeclaration/" + field;
            if (value == null || value.isNull()) {
                add(at, "champ obligatoire.");
                return null;
            }
            if (!value.isIntegralNumber() || !value.canConvertToInt() || value.intValue() < 1 || value.intValue() > 60) {
                add(at, "nombre entier de jours ouvrés, de 1 à 60, attendu.");
                return null;
            }
            return value.intValue();
        }

        CommissionCap commissionCap(JsonNode node, String at, Set<String> categories, Set<String> capped) {
            if (!object(node, at)) {
                return null;
            }
            fields(node, at, COMMISSION_CAP_FIELDS);
            List<String> covered = strings(node.get("categories"), at + "/categories", true, CODE);
            if (covered != null && covered.isEmpty()) {
                add(at + "/categories", "au moins une catégorie fiscale.");
            }
            if (covered != null) {
                for (int i = 0; i < covered.size(); i++) {
                    String category = covered.get(i);
                    if (!categories.contains(category)) {
                        add(at + "/categories/" + i, "catégorie fiscale inconnue du pack : " + category + ".");
                    } else if (!capped.add(category)) {
                        add(at + "/categories/" + i, "catégorie fiscale déjà plafonnée : " + category + ".");
                    }
                }
            }
            BigDecimal maxPercent = decimal(node, at, "maxPercent", true);
            if (maxPercent != null && maxPercent.compareTo(HUNDRED) > 0) {
                add(at + "/maxPercent", "taux entre 0 et 100 attendu (« " + maxPercent.toPlainString() + " »).");
                maxPercent = null;
            }
            return covered == null || maxPercent == null ? null : new CommissionCap(covered, maxPercent);
        }

        Integer days(JsonNode node, String field) {
            JsonNode value = node.get(field);
            String at = "/nonPayment/" + field;
            if (value == null || value.isNull()) {
                add(at, "champ obligatoire.");
                return null;
            }
            if (!value.isIntegralNumber() || !value.canConvertToInt() || value.intValue() < 1) {
                add(at, "nombre entier de jours, au moins 1, attendu.");
                return null;
            }
            return value.intValue();
        }

        void fields(JsonNode node, String at, Set<String> allowed) {
            for (String field : node.propertyNames()) {
                if (!allowed.contains(field)) {
                    add(at + "/" + field, "champ inconnu.");
                }
            }
        }

        boolean object(JsonNode node, String at) {
            if (node == null || !node.isObject()) {
                add(at, node == null || node.isNull() ? "champ obligatoire." : "objet JSON attendu.");
                return false;
            }
            return true;
        }

        String string(JsonNode parent, String at, String field, Pattern pattern, boolean required) {
            JsonNode node = parent.get(field);
            String pointer = at + "/" + field;
            if (node == null || node.isNull()) {
                if (required) {
                    add(pointer, "champ obligatoire.");
                }
                return null;
            }
            if (!node.isString()) {
                add(pointer, "texte attendu.");
                return null;
            }
            String value = node.asString();
            if (pattern != null && !pattern.matcher(value).matches()) {
                add(pointer, "format invalide (« " + value + " », motif " + pattern.pattern() + ").");
                return null;
            }
            return value;
        }

        LocalDate date(JsonNode parent, String pointer) {
            String value = string(parent, "", pointer.substring(1), null, true);
            if (value == null) {
                return null;
            }
            try {
                return LocalDate.parse(value);
            } catch (DateTimeParseException e) {
                add(pointer, "date AAAA-MM-JJ attendue (« " + value + " »).");
                return null;
            }
        }

        Map<String, String> text(JsonNode node, String at, boolean required) {
            if (node == null || node.isNull()) {
                if (required) {
                    add(at, "champ obligatoire.");
                }
                return null;
            }
            if (!object(node, at)) {
                return null;
            }
            fields(node, at, TEXT_FIELDS);
            Map<String, String> texts = new LinkedHashMap<>();
            for (String language : List.of("fr", "en")) {
                String value = string(node, at, language, null, language.equals("fr"));
                if (value != null && value.isBlank()) {
                    add(at + "/" + language, "libellé vide.");
                } else if (value != null) {
                    texts.put(language, value);
                }
            }
            return texts;
        }

        CurrencyCode currency(JsonNode node) {
            if (node == null || node.isNull()) {
                add("/currency", "champ obligatoire.");
                return null;
            }
            try {
                return CurrencyCode.valueOf(node.asString());
            } catch (IllegalArgumentException e) {
                add("/currency", "devise inconnue (« " + node.asString() + " »).");
                return null;
            }
        }

        RoundingRule rounding(JsonNode node) {
            if (node == null || node.isNull()) {
                return null;
            }
            if (!object(node, "/invoiceRounding")) {
                return null;
            }
            fields(node, "/invoiceRounding", ROUNDING_FIELDS);
            BigDecimal increment = decimal(node, "/invoiceRounding", "increment", true);
            if (increment != null && increment.signum() == 0) {
                add("/invoiceRounding/increment", "incrément strictement positif attendu.");
                increment = null;
            }
            String mode = string(node, "/invoiceRounding", "mode", null, true);
            if (mode != null && !ROUNDING_MODES.contains(mode)) {
                add("/invoiceRounding/mode", "mode inconnu (« " + mode + " ») ; modes : HALF_UP, UP, DOWN.");
                mode = null;
            }
            return increment == null || mode == null ? null : new RoundingRule(increment, RoundingMode.valueOf(mode));
        }

        List<String> languages(JsonNode node) {
            List<String> languages = strings(node, "/languages", true, null);
            if (languages == null) {
                return List.of();
            }
            if (languages.isEmpty()) {
                add("/languages", "au moins une langue.");
            }
            Set<String> seen = new HashSet<>();
            for (int i = 0; i < languages.size(); i++) {
                String language = languages.get(i);
                if (!LANGUAGES.contains(language) || !seen.add(language)) {
                    add("/languages/" + i, "langue inconnue ou en double (« " + language + " ») ; langues : fr, en.");
                }
            }
            return languages;
        }

        /** Liste de textes au motif donné ; null si absente ou mal formée. */
        List<String> strings(JsonNode node, String at, boolean required, Pattern pattern) {
            if (node == null || node.isNull()) {
                if (required) {
                    add(at, "champ obligatoire.");
                }
                return null;
            }
            if (!node.isArray()) {
                add(at, "liste attendue.");
                return null;
            }
            List<String> values = new ArrayList<>();
            for (int i = 0; i < node.size(); i++) {
                JsonNode item = node.get(i);
                if (!item.isString()) {
                    add(at + "/" + i, "texte attendu.");
                } else if (pattern != null && !pattern.matcher(item.asString()).matches()) {
                    add(at + "/" + i, "format invalide (« " + item.asString() + " », motif " + pattern.pattern() + ").");
                } else {
                    values.add(item.asString());
                }
            }
            return values;
        }

        <T> List<T> list(JsonNode parent, String at, String field, BiFunction<JsonNode, String, T> item) {
            JsonNode node = parent.get(field);
            String pointer = at + "/" + field;
            if (node == null || node.isNull()) {
                return List.of();
            }
            if (!node.isArray()) {
                add(pointer, "liste attendue.");
                return List.of();
            }
            List<T> items = new ArrayList<>();
            for (int i = 0; i < node.size(); i++) {
                items.add(item.apply(node.get(i), pointer + "/" + i));
            }
            return items;
        }

        BigDecimal decimal(JsonNode parent, String at, String field, boolean required) {
            String value = string(parent, at, field, null, required);
            if (value == null) {
                return null;
            }
            if (!DECIMAL.matcher(value).matches()) {
                add(at + "/" + field, "décimal positif en chaîne attendu (« " + value + " »).");
                return null;
            }
            return new BigDecimal(value);
        }

        BigDecimal amount(JsonNode parent, String at, String field, boolean required) {
            BigDecimal amount = decimal(parent, at, field, required);
            if (amount != null && currency != null && amount.stripTrailingZeros().scale() > currency.decimals()) {
                add(at + "/" + field, "montant avec trop de décimales pour " + currency + " (« "
                        + amount.toPlainString() + " »).");
                return null;
            }
            return amount;
        }

        TaxCategory category(JsonNode node, String at) {
            if (!object(node, at)) {
                return null;
            }
            fields(node, at, CATEGORY_FIELDS);
            String code = string(node, at, "code", CODE, true);
            Map<String, String> label = text(node.get("label"), at + "/label", true);
            return code == null || label == null ? null : new TaxCategory(code, label);
        }

        Tax tax(JsonNode node, String at, Set<String> categories) {
            if (!object(node, at)) {
                return null;
            }
            fields(node, at, TAX_FIELDS);
            String code = string(node, at, "code", CODE, true);
            Map<String, String> label = text(node.get("label"), at + "/label", true);
            BigDecimal rate = decimal(node, at, "rate", true);
            if (rate != null && rate.compareTo(BigDecimal.ONE) > 0) {
                add(at + "/rate", "taux entre 0 et 1 attendu (« " + rate.toPlainString() + " »).");
                rate = null;
            }
            List<String> taxed = strings(node.get("categories"), at + "/categories", true, CODE);
            if (taxed != null && taxed.isEmpty()) {
                add(at + "/categories", "au moins une catégorie fiscale.");
            }
            if (taxed != null) {
                for (int i = 0; i < taxed.size(); i++) {
                    if (!categories.contains(taxed.get(i))) {
                        add(at + "/categories/" + i, "catégorie fiscale inconnue du pack : " + taxed.get(i) + ".");
                    }
                }
            }
            boolean includeFees = false;
            JsonNode fees = node.get("includeFees");
            if (fees != null && !fees.isNull()) {
                if (!fees.isBoolean()) {
                    add(at + "/includeFees", "booléen attendu.");
                } else {
                    includeFees = fees.asBoolean();
                }
            }
            if (code == null || label == null || rate == null || taxed == null) {
                return null;
            }
            return new Tax(code, label, rate, taxed, includeFees);
        }

        List<String> linesOfBusiness(JsonNode node, String at, Set<String> taken) {
            List<String> lines = strings(node.get("linesOfBusiness"), at + "/linesOfBusiness", true, LINE_OF_BUSINESS);
            if (lines == null) {
                return null;
            }
            if (lines.isEmpty()) {
                add(at + "/linesOfBusiness", "au moins une branche.");
            }
            for (int i = 0; i < lines.size(); i++) {
                if (!taken.add(lines.get(i))) {
                    add(at + "/linesOfBusiness/" + i, "branche déjà couverte par une autre entrée : " + lines.get(i) + ".");
                }
            }
            return lines;
        }

        FeeScale scale(JsonNode node, String at, Set<String> taken) {
            if (!object(node, at)) {
                return null;
            }
            fields(node, at, SCALE_FIELDS);
            List<String> lines = linesOfBusiness(node, at, taken);
            JsonNode bandsNode = node.get("bands");
            if (bandsNode == null || !bandsNode.isArray() || bandsNode.isEmpty()) {
                add(at + "/bands", "liste d'au moins une tranche attendue.");
                return null;
            }
            List<FeeBand> bands = new ArrayList<>();
            BigDecimal previous = null;
            for (int i = 0; i < bandsNode.size(); i++) {
                String band = at + "/bands/" + i;
                JsonNode item = bandsNode.get(i);
                if (!object(item, band)) {
                    continue;
                }
                fields(item, band, BAND_FIELDS);
                boolean last = i == bandsNode.size() - 1;
                BigDecimal upTo = amount(item, band, "upTo", !last);
                if (last && item.has("upTo")) {
                    add(band, "la dernière tranche n'a pas de borne (upTo) : elle couvre toutes les primes au-delà.");
                }
                if (upTo != null && previous != null && upTo.compareTo(previous) <= 0) {
                    add(band + "/upTo", "les bornes doivent croître strictement (« " + upTo.toPlainString()
                            + " » après « " + previous.toPlainString() + " »).");
                }
                if (upTo != null) {
                    previous = upTo;
                }
                BigDecimal amount = amount(item, band, "amount", true);
                bands.add(new FeeBand(last ? null : upTo, amount));
            }
            return lines == null ? null : new FeeScale(lines, bands);
        }

        MotorLiabilityMinimum minimum(JsonNode node, String at, Set<String> taken) {
            if (!object(node, at)) {
                return null;
            }
            fields(node, at, MINIMUM_FIELDS);
            List<String> lines = linesOfBusiness(node, at, taken);
            RateTable table = table(node.get("table"), at + "/table");
            return lines == null || table == null ? null : new MotorLiabilityMinimum(lines, table);
        }

        RateTable table(JsonNode node, String at) {
            if (!object(node, at)) {
                return null;
            }
            fields(node, at, TABLE_FIELDS);
            String code = string(node, at, "code", TABLE_CODE, true);
            Map<String, String> label = text(node.get("label"), at + "/label", true);
            String policy = string(node, at, "hitPolicy", null, true);
            if (policy != null && !HIT_POLICIES.contains(policy)) {
                add(at + "/hitPolicy", "politique inconnue (« " + policy + " ») ; politiques : UNIQUE, FIRST.");
                policy = null;
            }
            List<String> inputs = strings(node.get("inputs"), at + "/inputs", true, VARIABLE);
            if (inputs != null && inputs.isEmpty()) {
                add(at + "/inputs", "au moins une entrée.");
            }
            if (inputs != null && new HashSet<>(inputs).size() != inputs.size()) {
                add(at + "/inputs", "entrée en double.");
            }
            List<RateTableRow> rows = new ArrayList<>();
            JsonNode rowsNode = node.get("rows");
            if (rowsNode == null || !rowsNode.isArray()) {
                add(at + "/rows", "liste attendue.");
            } else {
                for (int i = 0; i < rowsNode.size(); i++) {
                    String row = at + "/rows/" + i;
                    JsonNode item = rowsNode.get(i);
                    if (!object(item, row)) {
                        continue;
                    }
                    fields(item, row, ROW_FIELDS);
                    List<String> when = strings(item.get("when"), row + "/when", true, null);
                    if (when != null && inputs != null && when.size() != inputs.size()) {
                        add(row + "/when", "une cellule par entrée attendue (" + inputs.size() + "), " + when.size()
                                + " reçue(s).");
                    }
                    if (when != null) {
                        for (int k = 0; k < when.size(); k++) {
                            if (when.get(k).isBlank() || when.get(k).length() > MAX_CELL) {
                                add(row + "/when/" + k, "cellule vide ou trop longue.");
                            }
                        }
                    }
                    BigDecimal result = amount(item, row, "result", true);
                    if (when != null && result != null) {
                        rows.add(new RateTableRow(when, result));
                    }
                }
            }
            BigDecimal defaultResult = amount(node, at, "default", false);
            if (code == null || label == null || policy == null || inputs == null) {
                return null;
            }
            return new RateTable(code, label, policy, inputs, rows, defaultResult);
        }
    }
}
