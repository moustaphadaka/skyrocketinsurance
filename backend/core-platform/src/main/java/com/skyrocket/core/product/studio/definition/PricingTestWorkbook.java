package com.skyrocket.core.product.studio.definition;

import static com.skyrocket.core.product.studio.definition.WorkbookCells.lastFilled;
import static com.skyrocket.core.product.studio.definition.WorkbookCells.value;

import com.skyrocket.core.common.xlsx.WorkbookGuard;
import com.skyrocket.core.product.studio.definition.WorkbookCells.Unusable;
import com.skyrocket.kernel.error.FieldViolation;
import com.skyrocket.kernel.error.LocalizedMessage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.CellStyle;
import org.apache.poi.ss.usermodel.Font;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.JsonNodeFactory;
import tools.jackson.databind.node.ObjectNode;

/**
 * Classeur Excel des jeux de tests d'une version (§4.3, « devis de référence ») : l'actuaire y reporte les devis
 * calculés par sa note technique, l'atelier les charge comme jeux de tests, que la version doit retrouver à 100 %.
 *
 * <p>Feuille 0 (« Devis » ou « Quotes »), une ligne par devis. Ligne 1, les en-têtes : {@code Code}, {@code
 * Libellé (fr)}, {@code Libellé (en)}, {@code Formule}, {@code Options} (codes séparés par « ; »), un code de
 * variable tarifaire par colonne, {@code Prime <GARANTIE>} par garantie, {@code Total}, {@code TTC}, {@code
 * Tolérance}. À la lecture, les en-têtes se reconnaissent sans tenir compte de la casse, des accents ni de la
 * langue (« Label (fr) », « Plan », « Premium », « All taxes », « Tolerance ») ; seules les colonnes Code,
 * Formule, Total et celles des variables sont obligatoires. Feuille 1 (« Variables »), pour l'actuaire : type,
 * valeurs admises et bornes de chaque variable ; elle n'est pas relue.
 */
public final class PricingTestWorkbook {

    public static final String MEDIA_TYPE = WorkbookGuard.MEDIA_TYPE;

    private static final int COLUMN_WIDTH = 20 * 256;
    private static final JsonNodeFactory NODES = JsonNodeFactory.instance;
    private static final Set<String> TRUE = Set.of("vrai", "true", "oui", "yes");
    private static final Set<String> FALSE = Set.of("faux", "false", "non", "no");
    private static final List<String> PREMIUM_PREFIXES = List.of("prime ", "premium ");

    private enum Kind {
        CODE,
        LABEL_FR,
        LABEL_EN,
        PLAN,
        OPTIONS,
        VARIABLE,
        PREMIUM,
        TOTAL,
        INVOICE_TOTAL,
        TOLERANCE
    }

    private static final Map<String, Kind> FIXED = Map.ofEntries(
            Map.entry("code", Kind.CODE),
            Map.entry("libelle (fr)", Kind.LABEL_FR),
            Map.entry("label (fr)", Kind.LABEL_FR),
            Map.entry("libelle (en)", Kind.LABEL_EN),
            Map.entry("label (en)", Kind.LABEL_EN),
            Map.entry("formule", Kind.PLAN),
            Map.entry("plan", Kind.PLAN),
            Map.entry("options", Kind.OPTIONS),
            Map.entry("total", Kind.TOTAL),
            Map.entry("ttc", Kind.INVOICE_TOTAL),
            Map.entry("all taxes", Kind.INVOICE_TOTAL),
            Map.entry("tolerance", Kind.TOLERANCE));

    /** Colonne reconnue : sa nature et, pour une variable ou une prime, le code de la variable ou de la garantie. */
    private record Column(Kind kind, String code) {}

    private PricingTestWorkbook() {}

    /** Classeur des jeux de tests de la version, en-têtes et feuille des variables dans la langue demandée. */
    public static byte[] write(ProductDefinition definition, String language) {
        boolean english = "en".equals(language);
        PricingModel pricing = definition.pricing();
        List<PricingVariable> variables = pricing == null ? List.of() : pricing.variables();
        List<PricingTest> tests = pricing == null ? List.of() : pricing.tests();
        List<String> coverages = definition.coverages().stream().map(Coverage::code).toList();
        try (XSSFWorkbook workbook = new XSSFWorkbook(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            CellStyle bold = workbook.createCellStyle();
            Font font = workbook.createFont();
            font.setBold(true);
            bold.setFont(font);

            Sheet sheet = workbook.createSheet(english ? "Quotes" : "Devis");
            List<String> headers = new ArrayList<>(List.of(
                    "Code",
                    english ? "Label (fr)" : "Libellé (fr)",
                    english ? "Label (en)" : "Libellé (en)",
                    english ? "Plan" : "Formule",
                    "Options"));
            variables.forEach(variable -> headers.add(variable.code()));
            coverages.forEach(coverage -> headers.add((english ? "Premium " : "Prime ") + coverage));
            headers.addAll(List.of("Total", english ? "All taxes" : "TTC", english ? "Tolerance" : "Tolérance"));
            header(sheet, headers, bold);

            for (int t = 0; t < tests.size(); t++) {
                PricingTest test = tests.get(t);
                Row row = sheet.createRow(t + 1);
                int c = 0;
                text(row, c++, test.code());
                text(row, c++, test.label() == null ? null : test.label().fr());
                text(row, c++, test.label() == null ? null : test.label().en());
                text(row, c++, test.plan());
                text(row, c++, test.options().isEmpty() ? null : String.join("; ", test.options()));
                for (PricingVariable variable : variables) {
                    input(row, c++, test.inputs().get(variable.code()));
                }
                for (String coverage : coverages) {
                    amount(row, c++, test.expectedCoverages().get(coverage));
                }
                amount(row, c++, test.expectedTotal());
                amount(row, c++, test.expectedInvoiceTotal());
                amount(row, c, test.tolerance().signum() == 0 ? null : test.tolerance());
            }
            sheet.createFreezePane(1, 1);
            variablesSheet(workbook, variables, english, bold);
            workbook.write(out);
            return out.toByteArray();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /**
     * Lit un classeur et rend les jeux de tests, au format JSON {@code pricing.tests} de {@link DefinitionReader}.
     *
     * @throws com.skyrocket.kernel.error.BusinessException {@code VALIDATION_FAILED}, une violation par cellule
     *     en cause ({@code /workbook/0/{cellule}}) ou par colonne manquante ({@code /workbook/0})
     */
    public static ArrayNode read(byte[] bytes, ProductDefinition definition) {
        try (Workbook workbook = WorkbookGuard.open(bytes)) {
            Reading reading = new Reading(workbook, definition);
            ArrayNode tests = reading.read();
            if (!reading.violations.isEmpty()) {
                throw WorkbookGuard.refused(reading.violations);
            }
            return tests;
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static void header(Sheet sheet, List<String> headers, CellStyle bold) {
        Row header = sheet.createRow(0);
        for (int c = 0; c < headers.size(); c++) {
            Cell cell = header.createCell(c);
            cell.setCellValue(headers.get(c));
            cell.setCellStyle(bold);
            sheet.setColumnWidth(c, COLUMN_WIDTH);
        }
    }

    private static void text(Row row, int c, String value) {
        if (value != null) {
            row.createCell(c).setCellValue(value);
        }
    }

    /** Nombre en cellule numérique s'il y tient exactement, en texte sinon (rien ne se perd à l'aller-retour). */
    private static void amount(Row row, int c, BigDecimal value) {
        if (value == null) {
            return;
        }
        double number = value.doubleValue();
        if (BigDecimal.valueOf(number).compareTo(value) == 0) {
            row.createCell(c).setCellValue(number);
        } else {
            row.createCell(c).setCellValue(value.toPlainString());
        }
    }

    private static void input(Row row, int c, JsonNode value) {
        if (value == null || value.isNull()) {
            return;
        }
        if (value.isNumber()) {
            amount(row, c, value.decimalValue());
        } else if (value.isBoolean()) {
            row.createCell(c).setCellValue(value.booleanValue());
        } else {
            row.createCell(c).setCellValue(value.asString());
        }
    }

    private static void variablesSheet(
            XSSFWorkbook workbook, List<PricingVariable> variables, boolean english, CellStyle bold) {
        Sheet sheet = workbook.createSheet("Variables");
        header(sheet, english
                ? List.of("Code", "Label", "Type", "Allowed values", "Minimum", "Maximum")
                : List.of("Code", "Libellé", "Type", "Valeurs admises", "Minimum", "Maximum"), bold);
        for (int v = 0; v < variables.size(); v++) {
            PricingVariable variable = variables.get(v);
            Row row = sheet.createRow(v + 1);
            text(row, 0, variable.code());
            text(row, 1, variable.label() == null ? null : variable.label().in(english ? "en" : "fr"));
            text(row, 2, switch (variable.type()) {
                case NUMBER -> english ? "Number" : "Nombre";
                case TEXT -> english ? "Text" : "Texte";
                case BOOLEAN -> english ? "Boolean" : "Booléen";
            });
            String allowed = variable.type() == VariableType.BOOLEAN
                    ? (english ? "TRUE ; FALSE" : "VRAI ; FAUX")
                    : String.join(" ; ", variable.values());
            text(row, 3, allowed.isEmpty() ? null : allowed);
            amount(row, 4, variable.minimum());
            amount(row, 5, variable.maximum());
        }
    }

    /** Lecture d'un classeur : accumule les violations au lieu de s'arrêter à la première. */
    private static final class Reading {

        private final Workbook workbook;
        private final Map<String, PricingVariable> variables = new LinkedHashMap<>();
        private final List<String> coverages;
        private final List<String> plans;
        private final List<FieldViolation> violations = new ArrayList<>();
        private Sheet sheet;

        Reading(Workbook workbook, ProductDefinition definition) {
            this.workbook = workbook;
            if (definition.pricing() != null) {
                definition.pricing().variables().forEach(variable -> variables.put(variable.code(), variable));
            }
            this.coverages = definition.coverages().stream().map(Coverage::code).toList();
            this.plans = definition.plans().stream().map(Plan::code).toList();
        }

        ArrayNode read() {
            ArrayNode tests = NODES.arrayNode();
            if (workbook.getNumberOfSheets() == 0) {
                violations.add(new FieldViolation("/workbook", "REQUIRED", LocalizedMessage.of(
                        "Le classeur n'a aucune feuille.", "The workbook has no sheet.")));
                return tests;
            }
            sheet = workbook.getSheetAt(0);
            Row header = sheet.getRow(0);
            int last = header == null ? -1 : lastFilled(header);
            if (last < 0) {
                cell(0, 0, "REQUIRED",
                        "la ligne 1 doit porter les en-têtes : Code, Formule, les variables, Total.",
                        "row 1 must hold the headers: Code, Plan, the variables, Total.");
                return tests;
            }
            Map<Integer, Column> columns = columns(header, last);
            if (!violations.isEmpty()) {
                return tests;
            }
            Set<String> codes = new HashSet<>();
            for (int r = 1; r <= sheet.getLastRowNum(); r++) {
                Row row = sheet.getRow(r);
                if (row == null || blank(row, columns)) {
                    continue;
                }
                if (tests.size() == DefinitionReader.MAX_TESTS) {
                    violations.add(WorkbookCells.sheet(workbook, sheet, "TOO_MANY",
                            DefinitionReader.MAX_TESTS + " devis au plus.",
                            DefinitionReader.MAX_TESTS + " quotes at most."));
                    break;
                }
                tests.add(test(row, r, columns, codes));
            }
            return tests;
        }

        /** Colonnes reconnues, par index ; une colonne d'en-tête vide est ignorée. */
        private Map<Integer, Column> columns(Row header, int last) {
            Map<Integer, Column> columns = new LinkedHashMap<>();
            Set<Column> seen = new HashSet<>();
            for (int c = 0; c <= last; c++) {
                Object value = value(header.getCell(c));
                if (value == null) {
                    continue;
                }
                String label = value instanceof String text ? text.strip() : String.valueOf(value);
                Column column = column(label);
                if (column == null) {
                    cell(0, c, "INVALID_HEADER", unknownHeader(label, true), unknownHeader(label, false));
                } else if (!seen.add(column)) {
                    cell(0, c, "DUPLICATE", "colonne « " + label + " » en double.",
                            "duplicate column \"" + label + "\".");
                } else {
                    columns.put(c, column);
                }
            }
            required(seen, new Column(Kind.CODE, null), "« Code »", "\"Code\"");
            required(seen, new Column(Kind.PLAN, null), "« Formule »", "\"Plan\"");
            required(seen, new Column(Kind.TOTAL, null), "« Total »", "\"Total\"");
            for (String variable : variables.keySet()) {
                required(seen, new Column(Kind.VARIABLE, variable),
                        "de la variable " + variable, "of variable " + variable);
            }
            return columns;
        }

        private void required(Set<Column> seen, Column column, String fr, String en) {
            if (!seen.contains(column)) {
                violations.add(WorkbookCells.sheet(workbook, sheet, "REQUIRED",
                        "colonne " + fr + " manquante en ligne 1.", "column " + en + " missing from row 1."));
            }
        }

        private Column column(String label) {
            String normalized = normalize(label);
            Kind fixed = FIXED.get(normalized);
            if (fixed != null) {
                return new Column(fixed, null);
            }
            for (String prefix : PREMIUM_PREFIXES) {
                if (normalized.startsWith(prefix)) {
                    String coverage = label.strip().substring(prefix.length()).strip().toUpperCase(Locale.ROOT);
                    return coverages.contains(coverage) ? new Column(Kind.PREMIUM, coverage) : null;
                }
            }
            if (variables.containsKey(label)) {
                return new Column(Kind.VARIABLE, label);
            }
            for (String variable : variables.keySet()) {
                if (variable.equalsIgnoreCase(label)) {
                    return new Column(Kind.VARIABLE, variable);
                }
            }
            return null;
        }

        private String unknownHeader(String label, boolean french) {
            String names = String.join(", ", variables.keySet());
            String coverageNames = String.join(", ", coverages);
            return french
                    ? "colonne « " + label + " » inconnue. En-têtes admis : Code, Libellé (fr), Libellé (en), Formule,"
                            + " Options, les variables (" + names + "), Prime <garantie> (" + coverageNames
                            + "), Total, TTC, Tolérance."
                    : "unknown column \"" + label + "\". Allowed headers: Code, Label (fr), Label (en), Plan, Options,"
                            + " the variables (" + names + "), Premium <coverage> (" + coverageNames + "), Total,"
                            + " All taxes, Tolerance.";
        }

        private ObjectNode test(Row row, int r, Map<Integer, Column> columns, Set<String> codes) {
            ObjectNode test = NODES.objectNode();
            Map<Kind, Integer> at = new HashMap<>();
            columns.forEach((c, column) -> {
                if (column.kind() != Kind.VARIABLE && column.kind() != Kind.PREMIUM) {
                    at.put(column.kind(), c);
                }
            });
            String code = code(row, r, at.get(Kind.CODE), "code de devis", "quote code");
            if (code != null) {
                test.put("code", code);
                if (!codes.add(code)) {
                    cell(r, at.get(Kind.CODE), "DUPLICATE", "devis « " + code + " » en double.",
                            "duplicate quote \"" + code + "\".");
                }
            }
            label(row, r, at.get(Kind.LABEL_FR), at.get(Kind.LABEL_EN), test);
            String plan = code(row, r, at.get(Kind.PLAN), "code de formule", "plan code");
            if (plan != null) {
                test.put("plan", plan);
                if (!plans.contains(plan)) {
                    cell(r, at.get(Kind.PLAN), "INVALID_VALUE",
                            "formule « " + plan + " » inconnue ; formules : " + String.join(", ", plans) + ".",
                            "unknown plan \"" + plan + "\"; plans: " + String.join(", ", plans) + ".");
                }
            }
            options(row, r, at.get(Kind.OPTIONS), test);
            ObjectNode inputs = test.putObject("inputs");
            ObjectNode expected = NODES.objectNode();
            ObjectNode premiums = expected.putObject("coverages");
            columns.forEach((c, column) -> {
                if (column.kind() == Kind.VARIABLE) {
                    JsonNode input = input(r, c, variables.get(column.code()), value(row.getCell(c)));
                    if (input != null) {
                        inputs.set(column.code(), input);
                    }
                } else if (column.kind() == Kind.PREMIUM) {
                    BigDecimal premium = amount(r, c, value(row.getCell(c)), false);
                    if (premium != null) {
                        premiums.put(column.code(), premium.toPlainString());
                    }
                }
            });
            Object total = value(row.getCell(at.get(Kind.TOTAL)));
            if (total == null) {
                cell(r, at.get(Kind.TOTAL), "REQUIRED", "prime totale attendue manquante.",
                        "missing expected total premium.");
            } else {
                BigDecimal amount = amount(r, at.get(Kind.TOTAL), total, false);
                if (amount != null) {
                    expected.put("total", amount.toPlainString());
                }
            }
            BigDecimal invoiceTotal = optional(row, r, at.get(Kind.INVOICE_TOTAL));
            if (invoiceTotal != null) {
                expected.put("invoiceTotal", invoiceTotal.toPlainString());
            }
            test.set("expected", expected);
            BigDecimal tolerance = optional(row, r, at.get(Kind.TOLERANCE));
            if (tolerance != null) {
                test.put("tolerance", tolerance.toPlainString());
            }
            return test;
        }

        private String code(Row row, int r, int c, String fr, String en) {
            Object value = value(row.getCell(c));
            if (value == null) {
                cell(r, c, "REQUIRED", fr + " manquant.", en + " missing.");
                return null;
            }
            String code = text(value);
            if (!DefinitionReader.CODE.matcher(code).matches()) {
                cell(r, c, "INVALID_FORMAT",
                        fr + " attendu : majuscules, chiffres et _, 40 caractères au plus (par exemple TIERS_CONAKRY).",
                        en + " expected: capitals, digits and _, 40 characters at most (for example TIERS_CONAKRY).");
                return null;
            }
            return code;
        }

        private void label(Row row, int r, Integer frColumn, Integer enColumn, ObjectNode test) {
            String fr = frColumn == null ? null : labelText(row, r, frColumn);
            String en = enColumn == null ? null : labelText(row, r, enColumn);
            if (fr == null && en != null) {
                cell(r, frColumn == null ? enColumn : frColumn, "REQUIRED",
                        "libellé français manquant : il est obligatoire dès qu'un libellé anglais est saisi.",
                        "missing French label: it is required as soon as an English label is entered.");
            }
            if (fr != null) {
                ObjectNode label = test.putObject("label").put("fr", fr);
                if (en != null) {
                    label.put("en", en);
                }
            }
        }

        private String labelText(Row row, int r, int c) {
            Object value = value(row.getCell(c));
            if (value == null) {
                return null;
            }
            String text = text(value);
            if (text.length() > DefinitionReader.MAX_LABEL) {
                cell(r, c, "TOO_LONG", DefinitionReader.MAX_LABEL + " caractères au plus.",
                        DefinitionReader.MAX_LABEL + " characters at most.");
            }
            return text;
        }

        private void options(Row row, int r, Integer c, ObjectNode test) {
            Object value = c == null ? null : value(row.getCell(c));
            if (value == null) {
                return;
            }
            ArrayNode options = test.putArray("options");
            for (String part : text(value).split(";")) {
                String option = part.strip();
                if (option.isEmpty()) {
                    continue;
                }
                if (!coverages.contains(option)) {
                    cell(r, c, "INVALID_VALUE",
                            "option « " + option + " » inconnue ; garanties : " + String.join(", ", coverages) + ".",
                            "unknown option \"" + option + "\"; coverages: " + String.join(", ", coverages) + ".");
                }
                options.add(option);
            }
        }

        /** Valeur d'une variable selon son type : nombre, texte ou booléen, bornes et valeurs admises vérifiées. */
        private JsonNode input(int r, int c, PricingVariable variable, Object value) {
            String name = variable.code();
            if (value == null) {
                cell(r, c, "REQUIRED", name + " : valeur manquante.", name + ": missing value.");
                return null;
            }
            if (value instanceof Unusable) {
                cell(r, c, "INVALID_TYPE", name + " : cellule au format date ou en erreur.",
                        name + ": date-formatted or error cell.");
                return null;
            }
            return switch (variable.type()) {
                case NUMBER -> number(r, c, variable, value);
                case TEXT -> {
                    if (value instanceof Boolean) {
                        cell(r, c, "INVALID_TYPE", name + " : texte attendu.", name + ": text expected.");
                        yield null;
                    }
                    String text = text(value);
                    if (!variable.values().isEmpty() && !variable.values().contains(text)) {
                        String allowed = String.join(", ", variable.values());
                        cell(r, c, "INVALID_VALUE",
                                name + " : « " + text + " » n'est pas admis ; valeurs : " + allowed + ".",
                                name + ": \"" + text + "\" is not allowed; values: " + allowed + ".");
                        yield null;
                    }
                    yield NODES.stringNode(text);
                }
                case BOOLEAN -> {
                    if (value instanceof Boolean flag) {
                        yield NODES.booleanNode(flag);
                    }
                    String text = text(value).toLowerCase(Locale.ROOT);
                    if (TRUE.contains(text) || FALSE.contains(text)) {
                        yield NODES.booleanNode(TRUE.contains(text));
                    }
                    cell(r, c, "INVALID_TYPE", name + " : VRAI ou FAUX attendu (ou oui, non).",
                            name + ": TRUE or FALSE expected (or yes, no).");
                    yield null;
                }
            };
        }

        private JsonNode number(int r, int c, PricingVariable variable, Object value) {
            String name = variable.code();
            BigDecimal number = parse(value);
            if (number == null) {
                cell(r, c, "INVALID_TYPE", name + " : nombre attendu.", name + ": number expected.");
                return null;
            }
            if ((variable.minimum() != null && number.compareTo(variable.minimum()) < 0)
                    || (variable.maximum() != null && number.compareTo(variable.maximum()) > 0)) {
                String bounds = "[" + (variable.minimum() == null ? "" : variable.minimum().toPlainString()) + " ; "
                        + (variable.maximum() == null ? "" : variable.maximum().toPlainString()) + "]";
                cell(r, c, "OUT_OF_RANGE", name + " : valeur hors des bornes " + bounds + ".",
                        name + ": value outside the bounds " + bounds + ".");
                return null;
            }
            BigDecimal stripped = number.stripTrailingZeros();
            if (stripped.scale() <= 0) {
                try {
                    return NODES.numberNode(stripped.intValueExact());
                } catch (ArithmeticException tooLarge) {
                    try {
                        return NODES.numberNode(stripped.longValueExact());
                    } catch (ArithmeticException stillTooLarge) {
                        return NODES.numberNode(stripped.toBigIntegerExact());
                    }
                }
            }
            return NODES.numberNode(new BigDecimal(stripped.toPlainString()));
        }

        /**
         * Montant attendu : nombre (arrondi à 6 décimales, pour effacer le bruit des calculs du tableur), ou texte
         * numérique (espaces de milliers, virgule décimale) à 6 décimales au plus.
         */
        private BigDecimal amount(int r, int c, Object value, boolean unsignedOnly) {
            if (value == null) {
                return null;
            }
            BigDecimal amount = parse(value);
            String plain = amount == null ? "" : amount.toPlainString();
            boolean valid = amount != null
                    && (unsignedOnly ? DefinitionReader.DECIMAL : DefinitionReader.SIGNED_DECIMAL).matcher(plain).matches();
            if (!valid) {
                cell(r, c, "INVALID_FORMAT",
                        (unsignedOnly ? "nombre positif" : "nombre") + " attendu, 6 décimales au plus (par exemple 125000).",
                        (unsignedOnly ? "positive number" : "number") + " expected, 6 decimals at most (for example 125000).");
                return null;
            }
            return amount;
        }

        private BigDecimal optional(Row row, int r, Integer c) {
            return c == null ? null : amount(r, c, value(row.getCell(c)), true);
        }

        private static BigDecimal parse(Object value) {
            return switch (value) {
                case BigDecimal number -> {
                    // Une cellule numérique vient d'un double : 0,1 + 0,2 y vaut 0,30000000000000004.
                    BigDecimal rounded = number.setScale(6, RoundingMode.HALF_UP).stripTrailingZeros();
                    yield rounded.scale() < 0 ? rounded.setScale(0) : rounded;
                }
                case String text -> {
                    String plain = text.strip().replace(" ", "").replace("\u00A0", "").replace("\u202F", "")
                            .replace(',', '.');
                    try {
                        BigDecimal number = new BigDecimal(plain);
                        yield number.scale() < 0 ? number.setScale(0) : number;
                    } catch (NumberFormatException notANumber) {
                        yield null;
                    }
                }
                default -> null;
            };
        }

        private boolean blank(Row row, Map<Integer, Column> columns) {
            for (int c : columns.keySet()) {
                if (value(row.getCell(c)) != null) {
                    return false;
                }
            }
            return true;
        }

        private void cell(int r, int c, String code, String fr, String en) {
            violations.add(WorkbookCells.cell(workbook, sheet, r, c, code, fr, en));
        }

        /** Nombre sans zéros superflus ({@code 7} et non {@code 7.0}), booléen en minuscules, texte tel quel. */
        private static String text(Object value) {
            return switch (value) {
                case BigDecimal number -> number.toPlainString();
                case Boolean flag -> flag.toString();
                default -> value.toString().strip();
            };
        }

        private static String normalize(String label) {
            String decomposed = Normalizer.normalize(label.strip(), Normalizer.Form.NFD);
            return decomposed.replaceAll("\\p{M}", "").replaceAll("\\s+", " ").toLowerCase(Locale.ROOT);
        }
    }
}
