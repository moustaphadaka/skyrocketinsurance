package com.skyrocket.core.referential;

import com.skyrocket.core.common.xlsx.WorkbookGuard;
import com.skyrocket.kernel.error.BusinessException;
import com.skyrocket.kernel.error.FieldViolation;
import com.skyrocket.kernel.error.LocalizedMessage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.CellStyle;
import org.apache.poi.ss.usermodel.CellType;
import org.apache.poi.ss.usermodel.DateUtil;
import org.apache.poi.ss.usermodel.Font;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.ss.util.CellReference;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;

/**
 * Classeur Excel d'une liste de référentiel pour une juridiction : l'administrateur de la plateforme l'exporte, le
 * complète dans son tableur et le réimporte.
 *
 * <p>Feuille 0, les éléments : en ligne 1 les en-têtes, puis un élément par ligne : code, code du parent, libellé
 * français, libellé anglais, une colonne par attribut déclaré (dans l'ordre de la liste), début et fin de validité.
 * Feuille 1, les propriétés : B1 le code de la liste, B2 la juridiction, B3 le statut de validation, B4 la source.
 * À l'import, les feuilles et les colonnes se lisent par position, quelle que soit la langue des en-têtes ; les
 * erreurs portent un pointeur {@code /workbook/{feuille}/{cellule}} et citent la cellule.
 */
final class ReferentialWorkbook {

    /** Nombre maximal d'éléments d'une liste importée. */
    static final int MAX_ITEMS = 5_000;

    static final int MAX_CODE = 40;
    static final int MAX_LABEL = 200;
    static final int MAX_SOURCE = 1_000;
    private static final Pattern CODE = Pattern.compile("^[A-Z0-9][A-Z0-9_-]*$");
    private static final int COLUMN_WIDTH = 22 * 256;
    private static final int FIXED_COLUMNS = 4;

    /** Contenu lu d'un classeur, prêt à remplacer la portée {@code list} × {@code jurisdiction}. */
    record Sheet(
            String list, String jurisdiction, ValidationStatus status, String source, List<CodeListItem> items) {}

    private ReferentialWorkbook() {}

    /** Classeur des éléments d'une portée, en-têtes et libellés dans la langue demandée ({@code fr} ou {@code en}). */
    static byte[] write(CodeList list, String jurisdiction, List<CodeListItem> items, String language) {
        boolean english = "en".equals(language);
        Scope scope = list.scopes().stream()
                .filter(candidate -> candidate.jurisdiction().equals(jurisdiction))
                .findFirst()
                .orElse(null);
        try (XSSFWorkbook workbook = new XSSFWorkbook(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            CellStyle bold = workbook.createCellStyle();
            Font font = workbook.createFont();
            font.setBold(true);
            bold.setFont(font);
            CellStyle date = workbook.createCellStyle();
            date.setDataFormat(workbook.getCreationHelper().createDataFormat().getFormat("yyyy-mm-dd"));

            org.apache.poi.ss.usermodel.Sheet grid = workbook.createSheet(english ? "Items" : "Éléments");
            List<String> headers = new ArrayList<>(List.of(
                    "Code",
                    "Parent",
                    english ? "Label (French)" : "Libellé (français)",
                    english ? "Label (English)" : "Libellé (anglais)"));
            list.attributes().forEach(attribute -> headers.add(attribute.label().in(language)));
            headers.add(english ? "Valid from" : "Valide du");
            headers.add(english ? "Valid to" : "Valide au");
            Row header = grid.createRow(0);
            for (int c = 0; c < headers.size(); c++) {
                Cell cell = header.createCell(c);
                cell.setCellValue(headers.get(c));
                cell.setCellStyle(bold);
                grid.setColumnWidth(c, COLUMN_WIDTH);
            }
            grid.createFreezePane(0, 1);
            int validity = FIXED_COLUMNS + list.attributes().size();
            for (int r = 0; r < items.size(); r++) {
                CodeListItem item = items.get(r);
                Row row = grid.createRow(r + 1);
                row.createCell(0).setCellValue(item.code());
                if (item.parentCode() != null) {
                    row.createCell(1).setCellValue(item.parentCode());
                }
                row.createCell(2).setCellValue(item.label().fr());
                row.createCell(3).setCellValue(item.label().en());
                for (int a = 0; a < list.attributes().size(); a++) {
                    Attribute attribute = list.attributes().get(a);
                    Object value = item.attributes().get(attribute.code());
                    if (value != null) {
                        attributeCell(row.createCell(FIXED_COLUMNS + a), attribute.type(), value, date);
                    }
                }
                dateCell(row, validity, item.validFrom(), date);
                dateCell(row, validity + 1, item.validTo(), date);
            }

            org.apache.poi.ss.usermodel.Sheet properties = workbook.createSheet(english ? "Properties" : "Propriétés");
            properties.setColumnWidth(0, COLUMN_WIDTH);
            properties.setColumnWidth(1, 3 * COLUMN_WIDTH);
            property(properties, 0, english ? "List" : "Liste", bold).setCellValue(list.code());
            property(properties, 1, english ? "Jurisdiction" : "Juridiction", bold).setCellValue(jurisdiction);
            property(properties, 2, english ? "Status" : "Statut", bold).setCellValue(
                    (scope == null ? ValidationStatus.TO_VALIDATE : scope.status()).name());
            Cell source = property(properties, 3, "Source", bold);
            if (scope != null && scope.source() != null) {
                source.setCellValue(scope.source());
            }
            workbook.write(out);
            return out.toByteArray();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static void attributeCell(Cell cell, AttributeType type, Object value, CellStyle date) {
        switch (type) {
            case NUMBER -> cell.setCellValue(new BigDecimal(value.toString()).doubleValue());
            case DATE -> {
                cell.setCellValue(LocalDate.parse(value.toString()));
                cell.setCellStyle(date);
            }
            case BOOLEAN -> cell.setCellValue(Boolean.parseBoolean(value.toString()));
            case TEXT -> cell.setCellValue(value.toString());
        }
    }

    private static void dateCell(Row row, int column, LocalDate value, CellStyle date) {
        if (value != null) {
            Cell cell = row.createCell(column);
            cell.setCellValue(value);
            cell.setCellStyle(date);
        }
    }

    private static Cell property(org.apache.poi.ss.usermodel.Sheet sheet, int index, String label, CellStyle bold) {
        Row row = sheet.createRow(index);
        Cell name = row.createCell(0);
        name.setCellValue(label);
        name.setCellStyle(bold);
        return row.createCell(1);
    }

    /**
     * Lit le classeur d'une portée.
     *
     * @param parentCodes codes de la liste parente dans la juridiction, pour une liste rattachée à une autre (le
     *     modèle à sa marque) ; ignoré sinon
     * @throws BusinessException {@code VALIDATION_FAILED}, avec une violation par cellule en cause, si le fichier
     *     n'est pas un classeur lisible, s'il est celui d'une autre liste ou d'une autre juridiction, ou si des
     *     cellules sont invalides (code, parent, libellé, attribut, validité)
     */
    static Sheet read(CodeList list, String jurisdiction, byte[] bytes, Set<String> parentCodes) {
        try (Workbook workbook = WorkbookGuard.open(bytes)) {
            Reading reading = new Reading(workbook, list, jurisdiction, parentCodes);
            Sheet sheet = reading.read();
            if (!reading.violations.isEmpty()) {
                throw WorkbookGuard.refused(reading.violations);
            }
            return sheet;
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** Valeur d'une cellule en erreur (#N/A, #DIV/0!…). */
    private enum Unusable {
        ERROR
    }

    /** Élément lu et la ligne d'où il vient (0 pour la ligne 1). */
    private record Line(int row, CodeListItem item) {}

    /** Lecture d'un classeur : accumule les violations au lieu de s'arrêter à la première. */
    private static final class Reading {

        private final Workbook workbook;
        private final CodeList list;
        private final String jurisdiction;
        private final Set<String> parentCodes;
        private final List<FieldViolation> violations = new ArrayList<>();

        Reading(Workbook workbook, CodeList list, String jurisdiction, Set<String> parentCodes) {
            this.workbook = workbook;
            this.list = list;
            this.jurisdiction = jurisdiction;
            this.parentCodes = parentCodes;
        }

        Sheet read() {
            if (workbook.getNumberOfSheets() == 0) {
                violations.add(new FieldViolation("/workbook", "REQUIRED", LocalizedMessage.of(
                        "Le classeur n'a aucune feuille.", "The workbook has no sheet.")));
                return null;
            }
            ValidationStatus status = ValidationStatus.TO_VALIDATE;
            String source = null;
            if (workbook.getNumberOfSheets() < 2) {
                violations.add(new FieldViolation("/workbook/1", "REQUIRED", LocalizedMessage.of(
                        "Le classeur n'a pas de feuille des propriétés (liste, juridiction) : exportez la liste pour"
                                + " partir du bon modèle.",
                        "The workbook has no properties sheet (list, jurisdiction): export the list to start from the"
                                + " right template.")));
            } else {
                org.apache.poi.ss.usermodel.Sheet properties = workbook.getSheetAt(1);
                expect(properties, 0, list.code(), "OTHER_LIST",
                        "ce classeur est celui de la liste ", "this workbook belongs to list ");
                expect(properties, 1, jurisdiction, "OTHER_JURISDICTION",
                        "ce classeur est celui de la juridiction ", "this workbook belongs to jurisdiction ");
                status = status(properties);
                source = source(properties);
            }
            List<Line> lines = lines(workbook.getSheetAt(0));
            parents(workbook.getSheetAt(0), lines);
            return new Sheet(list.code(), jurisdiction, status, source, lines.stream().map(Line::item).toList());
        }

        private void expect(
                org.apache.poi.ss.usermodel.Sheet properties, int r, String expected, String code, String fr, String en) {
            Object value = value(cellAt(properties, r, 1));
            if (value == null) {
                cell(properties, r, 1, "REQUIRED",
                        "cellule vide : attendu " + expected + ".", "empty cell: expected " + expected + ".");
            } else if (!(value instanceof String text) || !text.equals(expected)) {
                String found = text(value);
                cell(properties, r, 1, code,
                        fr + found + ", pas " + expected + " : exportez " + list.code() + " (" + jurisdiction
                                + ") pour la modifier.",
                        en + found + ", not " + expected + ": export " + list.code() + " (" + jurisdiction
                                + ") to edit it.");
            }
        }

        private ValidationStatus status(org.apache.poi.ss.usermodel.Sheet properties) {
            Object value = value(cellAt(properties, 2, 1));
            if (value == null) {
                return ValidationStatus.TO_VALIDATE;
            }
            String text = text(value).toUpperCase(Locale.ROOT);
            for (ValidationStatus status : ValidationStatus.values()) {
                if (status.name().equals(text)) {
                    return status;
                }
            }
            cell(properties, 2, 1, "INVALID_VALUE",
                    "statut attendu : VALIDATED ou TO_VALIDATE.", "expected status: VALIDATED or TO_VALIDATE.");
            return ValidationStatus.TO_VALIDATE;
        }

        private String source(org.apache.poi.ss.usermodel.Sheet properties) {
            Object value = value(cellAt(properties, 3, 1));
            if (value == null) {
                return null;
            }
            String text = text(value);
            if (text.length() > MAX_SOURCE) {
                cell(properties, 3, 1, "TOO_LONG",
                        MAX_SOURCE + " caractères au plus.", MAX_SOURCE + " characters at most.");
            }
            return text;
        }

        private List<Line> lines(org.apache.poi.ss.usermodel.Sheet grid) {
            int validity = FIXED_COLUMNS + list.attributes().size();
            Set<String> seen = new HashSet<>();
            List<Line> lines = new ArrayList<>();
            for (int r = 1; r <= grid.getLastRowNum(); r++) {
                Row row = grid.getRow(r);
                if (row == null || blank(row, validity + 1)) {
                    continue;
                }
                if (lines.size() == MAX_ITEMS) {
                    cell(grid, r, 0, "TOO_LARGE",
                            MAX_ITEMS + " éléments au plus.", MAX_ITEMS + " items at most.");
                    break;
                }
                String code = code(grid, r, seen);
                String parent = optionalText(grid, r, 1);
                if (parent != null && list.parentList() == null) {
                    cell(grid, r, 1, "UNEXPECTED",
                            "la liste " + list.code() + " n'a pas de parents : laissez la colonne vide.",
                            "list " + list.code() + " has no parents: leave the column empty.");
                }
                String fr = label(grid, r, 2);
                String en = label(grid, r, 3);
                Map<String, Object> attributes = new LinkedHashMap<>();
                for (int a = 0; a < list.attributes().size(); a++) {
                    Attribute attribute = list.attributes().get(a);
                    Object value = attribute(grid, r, FIXED_COLUMNS + a, attribute);
                    if (value != null) {
                        attributes.put(attribute.code(), value);
                    }
                }
                LocalDate from = date(grid, r, validity);
                LocalDate to = date(grid, r, validity + 1);
                if (from != null && to != null && to.isBefore(from)) {
                    cell(grid, r, validity + 1, "INVALID_RANGE",
                            "la fin de validité précède le début (" + from + ").",
                            "the end of validity precedes the start (" + from + ").");
                }
                lines.add(new Line(r, new CodeListItem(
                        code,
                        jurisdiction,
                        parent,
                        new Labels(fr == null ? "" : fr, en == null ? "" : en),
                        attributes,
                        from,
                        to,
                        (lines.size() + 1) * 10)));
            }
            return lines;
        }

        private String code(org.apache.poi.ss.usermodel.Sheet grid, int r, Set<String> seen) {
            Object value = value(cellAt(grid, r, 0));
            if (value == null) {
                cell(grid, r, 0, "REQUIRED", "code obligatoire.", "code required.");
                return null;
            }
            if (!(value instanceof String) && !(value instanceof BigDecimal)) {
                cell(grid, r, 0, "INVALID_TYPE", "le code est un texte.", "the code is text.");
                return null;
            }
            String code = text(value);
            if (code.length() > MAX_CODE || !CODE.matcher(code).matches()) {
                cell(grid, r, 0, "INVALID_FORMAT",
                        "code de " + MAX_CODE + " caractères au plus : majuscules, chiffres, « _ » et « - ».",
                        "code of " + MAX_CODE + " characters at most: capitals, digits, \"_\" and \"-\".");
                return code;
            }
            if (!seen.add(code)) {
                cell(grid, r, 0, "DUPLICATE", "le code " + code + " figure déjà plus haut.",
                        "code " + code + " already appears above.");
            }
            return code;
        }

        private String optionalText(org.apache.poi.ss.usermodel.Sheet grid, int r, int c) {
            Object value = value(cellAt(grid, r, c));
            if (value == null) {
                return null;
            }
            if (value instanceof LocalDate || value instanceof Unusable) {
                cell(grid, r, c, "INVALID_TYPE", "texte attendu.", "text expected.");
                return null;
            }
            return text(value);
        }

        private String label(org.apache.poi.ss.usermodel.Sheet grid, int r, int c) {
            Object value = value(cellAt(grid, r, c));
            if (value == null) {
                cell(grid, r, c, "REQUIRED", "libellé obligatoire.", "label required.");
                return null;
            }
            String label = optionalText(grid, r, c);
            if (label != null && label.length() > MAX_LABEL) {
                cell(grid, r, c, "TOO_LONG", MAX_LABEL + " caractères au plus.", MAX_LABEL + " characters at most.");
            }
            return label;
        }

        private Object attribute(org.apache.poi.ss.usermodel.Sheet grid, int r, int c, Attribute attribute) {
            Object value = value(cellAt(grid, r, c));
            if (value == null) {
                if (attribute.required()) {
                    cell(grid, r, c, "REQUIRED",
                            attribute.label().fr() + " obligatoire.", attribute.label().en() + " required.");
                }
                return null;
            }
            Object typed = switch (attribute.type()) {
                case TEXT -> value instanceof LocalDate || value instanceof Unusable ? null : text(value);
                case NUMBER -> value instanceof BigDecimal number ? number : null;
                case DATE -> value instanceof LocalDate date ? date.toString() : null;
                case BOOLEAN -> value instanceof Boolean flag ? flag : null;
            };
            if (typed == null) {
                cell(grid, r, c, "INVALID_TYPE", expected(attribute.type(), true), expected(attribute.type(), false));
            }
            return typed;
        }

        private static String expected(AttributeType type, boolean french) {
            return switch (type) {
                case TEXT -> french ? "texte attendu." : "text expected.";
                case NUMBER -> french ? "nombre attendu (cellule numérique)." : "number expected (numeric cell).";
                case DATE -> french ? "date attendue (cellule au format date)." : "date expected (date-formatted cell).";
                case BOOLEAN -> french ? "booléen attendu (VRAI ou FAUX)." : "boolean expected (TRUE or FALSE).";
            };
        }

        private LocalDate date(org.apache.poi.ss.usermodel.Sheet grid, int r, int c) {
            Object value = value(cellAt(grid, r, c));
            if (value == null) {
                return null;
            }
            if (value instanceof LocalDate date) {
                return date;
            }
            cell(grid, r, c, "INVALID_TYPE", expected(AttributeType.DATE, true), expected(AttributeType.DATE, false));
            return null;
        }

        /**
         * Parents : dans la liste elle-même pour une hiérarchie (le parent doit figurer dans le classeur, sans
         * boucle), dans la liste parente sinon.
         */
        private void parents(org.apache.poi.ss.usermodel.Sheet grid, List<Line> lines) {
            if (list.parentList() == null) {
                return;
            }
            if (!list.hierarchical()) {
                for (Line line : lines) {
                    String parent = line.item().parentCode();
                    if (parent != null && !parentCodes.contains(parent)) {
                        unknownParent(grid, line.row(), parent, list.parentList());
                    }
                }
                return;
            }
            Map<String, String> parentOf = new HashMap<>();
            for (Line line : lines) {
                if (line.item().code() != null) {
                    parentOf.putIfAbsent(line.item().code(), line.item().parentCode());
                }
            }
            for (Line line : lines) {
                String parent = line.item().parentCode();
                if (parent == null) {
                    continue;
                }
                if (!parentOf.containsKey(parent)) {
                    unknownParent(grid, line.row(), parent, list.code());
                    continue;
                }
                if (line.item().code() == null) {
                    continue;
                }
                List<String> chain = new ArrayList<>(List.of(line.item().code(), parent));
                Set<String> visited = new HashSet<>(chain);
                String next = parentOf.get(parent);
                while (next != null && parentOf.containsKey(next) && visited.add(next)) {
                    chain.add(next);
                    next = parentOf.get(next);
                }
                if (next != null && parentOf.containsKey(next)) {
                    chain.add(next);
                    String path = String.join(" → ", chain);
                    cell(grid, line.row(), 1, "CYCLE",
                            "la chaîne des parents boucle (" + path + ").",
                            "the chain of parents loops (" + path + ").");
                }
            }
        }

        private void unknownParent(org.apache.poi.ss.usermodel.Sheet grid, int r, String parent, String parentList) {
            cell(grid, r, 1, "UNKNOWN_PARENT",
                    "le parent " + parent + " n'existe pas dans " + parentList + " (" + jurisdiction + ").",
                    "parent " + parent + " does not exist in " + parentList + " (" + jurisdiction + ").");
        }

        private void cell(org.apache.poi.ss.usermodel.Sheet sheet, int r, int c, String code, String fr, String en) {
            String address = new CellReference(r, c).formatAsString(false);
            violations.add(new FieldViolation(
                    "/workbook/" + workbook.getSheetIndex(sheet) + "/" + address,
                    code,
                    LocalizedMessage.of(
                            "Feuille « " + sheet.getSheetName() + " », cellule " + address + " : " + fr,
                            "Sheet \"" + sheet.getSheetName() + "\", cell " + address + ": " + en)));
        }

        private static Cell cellAt(org.apache.poi.ss.usermodel.Sheet sheet, int r, int c) {
            Row row = sheet.getRow(r);
            return row == null ? null : row.getCell(c);
        }

        private static boolean blank(Row row, int lastColumn) {
            for (int c = 0; c <= lastColumn; c++) {
                if (value(row.getCell(c)) != null) {
                    return false;
                }
            }
            return true;
        }

        /** Nombre sans zéros superflus ({@code 7} et non {@code 7.0}), booléen en minuscules, texte tel quel. */
        private static String text(Object value) {
            return switch (value) {
                case BigDecimal number -> number.toPlainString();
                case Boolean flag -> flag.toString();
                default -> value.toString().strip();
            };
        }

        /**
         * Valeur d'une cellule : null si vide, texte, nombre ({@link BigDecimal}), date ({@link LocalDate}), booléen,
         * ou {@link Unusable}. Une formule vaut sa dernière valeur calculée.
         */
        private static Object value(Cell cell) {
            if (cell == null) {
                return null;
            }
            CellType type = cell.getCellType() == CellType.FORMULA ? cell.getCachedFormulaResultType() : cell.getCellType();
            return switch (type) {
                case STRING -> cell.getStringCellValue().isBlank() ? null : cell.getStringCellValue().strip();
                case NUMERIC -> DateUtil.isCellDateFormatted(cell)
                        ? cell.getLocalDateTimeCellValue().toLocalDate()
                        : number(cell.getNumericCellValue());
                case BOOLEAN -> cell.getBooleanCellValue();
                case ERROR -> Unusable.ERROR;
                default -> null;
            };
        }

        private static BigDecimal number(double value) {
            BigDecimal number = BigDecimal.valueOf(value).stripTrailingZeros();
            return number.scale() < 0 ? number.setScale(0) : number;
        }
    }
}
