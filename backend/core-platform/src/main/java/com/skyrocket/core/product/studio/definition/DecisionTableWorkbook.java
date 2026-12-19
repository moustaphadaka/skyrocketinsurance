package com.skyrocket.core.product.studio.definition;

import com.skyrocket.kernel.error.BusinessException;
import com.skyrocket.kernel.error.ErrorCode;
import com.skyrocket.kernel.error.FieldViolation;
import com.skyrocket.kernel.error.LocalizedMessage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.zip.ZipInputStream;
import org.apache.poi.openxml4j.util.ZipSecureFile;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.CellStyle;
import org.apache.poi.ss.usermodel.CellType;
import org.apache.poi.ss.usermodel.DateUtil;
import org.apache.poi.ss.usermodel.Font;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.ss.usermodel.WorkbookFactory;
import org.apache.poi.ss.util.CellReference;
import org.apache.poi.ss.util.WorkbookUtil;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;

/**
 * Classeur Excel d'une table de décision (§4.3, « import et export Excel ») : les actuaires exportent la table,
 * la retravaillent dans leur tableur et la réimportent.
 *
 * <p>Feuille 0, la grille : en ligne 1 les codes des entrées puis l'en-tête du résultat (« Résultat » ou
 * « Result ») ; une ligne par règle ensuite, conditions en texte (syntaxe des cellules de table), résultat
 * numérique. Feuille 1, les propriétés : B1 le code de la table, B2 la politique de résultat, B3 le résultat par
 * défaut (vide s'il n'y en a pas). À l'import, les feuilles se lisent par position, quelle que soit la langue de
 * leurs noms ; les erreurs portent un pointeur {@code /workbook/{feuille}/{cellule}} et citent la cellule.
 */
public final class DecisionTableWorkbook {

    public static final String MEDIA_TYPE = "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet";

    /** Taille maximale d'un classeur importé : 1 Mio. */
    public static final int MAX_BYTES = 1_048_576;

    /**
     * Taille décompressée maximale du classeur entier : 4 Mio. Apache POI lit chaque partie XML en DOM, pour 15 à
     * 20 fois sa taille en mémoire ; une table de 1 000 lignes en occupe moins de 1 Mio.
     */
    public static final int MAX_INFLATED_BYTES = 4 * 1_048_576;

    /** Taille décompressée maximale d'une entrée du classeur (défense contre les bombes zip). */
    static final long MAX_ENTRY_BYTES = 64L * 1024 * 1024;

    private static final Set<String> RESULT_HEADERS = Set.of("résultat", "resultat", "result");
    private static final int COLUMN_WIDTH = 22 * 256;

    static {
        ZipSecureFile.setMaxEntrySize(MAX_ENTRY_BYTES);
    }

    private DecisionTableWorkbook() {}

    /** Classeur de la table, en-têtes et libellés dans la langue demandée ({@code fr} ou {@code en}). */
    public static byte[] write(DecisionTable table, String language) {
        boolean english = "en".equals(language);
        try (XSSFWorkbook workbook = new XSSFWorkbook(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            CellStyle bold = workbook.createCellStyle();
            Font font = workbook.createFont();
            font.setBold(true);
            bold.setFont(font);

            String code = table.code().length() > 31 ? table.code().substring(0, 31) : table.code();
            Sheet grid = workbook.createSheet(WorkbookUtil.createSafeSheetName(code));
            int columns = table.inputs().size();
            Row header = grid.createRow(0);
            for (int c = 0; c < columns; c++) {
                header.createCell(c).setCellValue(table.inputs().get(c));
            }
            header.createCell(columns).setCellValue(english ? "Result" : "Résultat");
            for (int c = 0; c <= columns; c++) {
                header.getCell(c).setCellStyle(bold);
                grid.setColumnWidth(c, COLUMN_WIDTH);
            }
            grid.createFreezePane(0, 1);
            for (int r = 0; r < table.rows().size(); r++) {
                TableRow rule = table.rows().get(r);
                Row row = grid.createRow(r + 1);
                for (int c = 0; c < columns; c++) {
                    row.createCell(c).setCellValue(c < rule.when().size() ? rule.when().get(c) : "-");
                }
                row.createCell(columns).setCellValue(rule.result().doubleValue());
            }

            Sheet properties = workbook.createSheet(english ? "Properties" : "Propriétés");
            properties.setColumnWidth(0, COLUMN_WIDTH);
            properties.setColumnWidth(1, COLUMN_WIDTH);
            property(properties, 0, "Code", bold).setCellValue(table.code());
            property(properties, 1, english ? "Hit policy" : "Politique de résultat", bold)
                    .setCellValue(table.hitPolicy().name());
            Cell fallback = property(properties, 2, english ? "Default result" : "Résultat par défaut", bold);
            if (table.defaultResult() != null) {
                fallback.setCellValue(table.defaultResult().doubleValue());
            } else {
                fallback.setBlank();
            }
            workbook.write(out);
            return out.toByteArray();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static Cell property(Sheet sheet, int index, String label, CellStyle bold) {
        Row row = sheet.createRow(index);
        Cell name = row.createCell(0);
        name.setCellValue(label);
        name.setCellStyle(bold);
        return row.createCell(1);
    }

    /**
     * Lit un classeur.
     *
     * @throws BusinessException {@code VALIDATION_FAILED}, avec une violation par cellule en cause, si le fichier
     *     n'est pas un classeur, dépasse {@link #MAX_BYTES} ou porte des cellules illisibles
     */
    public static TableSheet read(byte[] bytes) {
        if (bytes.length > MAX_BYTES) {
            throw refused(List.of(new FieldViolation("/workbook", "TOO_LARGE", LocalizedMessage.of(
                    "Classeur trop volumineux : " + MAX_BYTES / 1024 + " Kio au plus.",
                    "Workbook too large: " + MAX_BYTES / 1024 + " KiB at most."))));
        }
        if (inflatesBeyond(bytes, MAX_INFLATED_BYTES)) {
            throw refused(List.of(new FieldViolation("/workbook", "TOO_LARGE", LocalizedMessage.of(
                    "Classeur trop volumineux une fois décompressé : " + MAX_INFLATED_BYTES / 1_048_576
                            + " Mio au plus.",
                    "Workbook too large once decompressed: " + MAX_INFLATED_BYTES / 1_048_576
                            + " MiB at most."))));
        }
        Workbook workbook;
        try {
            workbook = WorkbookFactory.create(new ByteArrayInputStream(bytes));
        } catch (IOException | RuntimeException unreadable) {
            throw refused(List.of(new FieldViolation("/workbook", "INVALID_FORMAT", LocalizedMessage.of(
                    "Ce fichier n'est pas un classeur Excel lisible (.xlsx).",
                    "This file is not a readable Excel workbook (.xlsx)."))));
        }
        try (workbook) {
            Reading reading = new Reading(workbook);
            TableSheet sheet = reading.read();
            if (!reading.violations.isEmpty()) {
                throw refused(reading.violations);
            }
            return sheet;
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /**
     * Vrai si les entrées de l'archive dépassent {@code limit} octets une fois décompressées. La lecture s'arrête
     * dès la limite franchie. Un fichier que {@link ZipInputStream} ne sait pas lire est laissé à Apache POI, qui le
     * refuse ou le lit sous ses propres limites (un classeur .xls n'est pas compressé).
     */
    private static boolean inflatesBeyond(byte[] bytes, long limit) {
        byte[] buffer = new byte[8192];
        long total = 0;
        try (ZipInputStream zip = new ZipInputStream(new ByteArrayInputStream(bytes))) {
            while (zip.getNextEntry() != null) {
                for (int read; (read = zip.read(buffer)) > 0; ) {
                    total += read;
                    if (total > limit) {
                        return true;
                    }
                }
            }
        } catch (IOException | RuntimeException unreadable) {
            return false;
        }
        return false;
    }

    private static BusinessException refused(List<FieldViolation> violations) {
        return new BusinessException(
                ErrorCode.VALIDATION_FAILED,
                LocalizedMessage.of(
                        "Classeur illisible (" + violations.size() + " erreur(s)) : voir errors.",
                        "Unreadable workbook (" + violations.size() + " error(s)): see errors."),
                violations,
                List.of());
    }

    /** Valeur d'une cellule qui n'est ni du texte, ni un nombre, ni un booléen. */
    private enum Unusable {
        DATE,
        ERROR
    }

    /** Lecture d'un classeur : accumule les violations au lieu de s'arrêter à la première. */
    private static final class Reading {

        private final Workbook workbook;
        private final List<FieldViolation> violations = new ArrayList<>();

        Reading(Workbook workbook) {
            this.workbook = workbook;
        }

        TableSheet read() {
            if (workbook.getNumberOfSheets() == 0) {
                violations.add(new FieldViolation("/workbook", "REQUIRED", LocalizedMessage.of(
                        "Le classeur n'a aucune feuille.", "The workbook has no sheet.")));
                return null;
            }
            Sheet grid = workbook.getSheetAt(0);
            Row header = grid.getRow(0);
            int resultColumn = header == null ? -1 : lastFilled(header);
            if (resultColumn < 0) {
                cell(grid, 0, 0, "REQUIRED",
                        "la ligne 1 doit porter les codes des entrées, puis « Résultat ».",
                        "row 1 must hold the input codes, then \"Result\".");
                return null;
            }
            List<String> inputs = inputs(grid, header, resultColumn);
            List<TableRow> rows = rows(grid, resultColumn);
            if (workbook.getNumberOfSheets() < 2) {
                return new TableSheet(null, null, null, false, inputs, rows);
            }
            Sheet properties = workbook.getSheetAt(1);
            Object code = value(cellAt(properties, 0, 1));
            HitPolicy hitPolicy = hitPolicy(properties);
            Object fallback = value(cellAt(properties, 2, 1));
            BigDecimal defaultResult = fallback == null ? null : decimal(properties, 2, 1, fallback);
            return new TableSheet(
                    code == null ? null : text(code), hitPolicy, defaultResult, true, inputs, rows);
        }

        private List<String> inputs(Sheet grid, Row header, int resultColumn) {
            Object result = value(header.getCell(resultColumn));
            if (!(result instanceof String label) || !RESULT_HEADERS.contains(label.strip().toLowerCase(Locale.ROOT))) {
                cell(grid, 0, resultColumn, "INVALID_HEADER",
                        "la dernière colonne de l'en-tête doit être « Résultat ».",
                        "the last header column must be \"Result\".");
            }
            if (resultColumn > DefinitionReader.MAX_TABLE_INPUTS) {
                sheet(grid, 0, "TOO_MANY",
                        DefinitionReader.MAX_TABLE_INPUTS + " entrées au plus.",
                        DefinitionReader.MAX_TABLE_INPUTS + " inputs at most.");
            }
            List<String> inputs = new ArrayList<>();
            Set<String> seen = new HashSet<>();
            for (int c = 0; c < resultColumn; c++) {
                Object value = value(header.getCell(c));
                String input = value instanceof String text ? text.strip() : null;
                if (input == null || !DefinitionReader.IDENTIFIER.matcher(input).matches()) {
                    cell(grid, 0, c, "INVALID_FORMAT",
                            "code d'entrée attendu (une variable du modèle, par exemple puissanceFiscale).",
                            "input code expected (a model variable, for example puissanceFiscale).");
                } else if (!seen.add(input)) {
                    cell(grid, 0, c, "DUPLICATE", "entrée « " + input + " » en double.",
                            "duplicate input \"" + input + "\".");
                }
                inputs.add(input == null ? "" : input);
            }
            return inputs;
        }

        private List<TableRow> rows(Sheet grid, int resultColumn) {
            List<TableRow> rows = new ArrayList<>();
            for (int r = 1; r <= grid.getLastRowNum(); r++) {
                Row row = grid.getRow(r);
                if (row == null || blank(row, resultColumn)) {
                    continue;
                }
                if (rows.size() == DefinitionReader.MAX_ROWS) {
                    sheet(grid, 0, "TOO_MANY",
                            DefinitionReader.MAX_ROWS + " lignes au plus.",
                            DefinitionReader.MAX_ROWS + " rows at most.");
                    break;
                }
                List<String> when = new ArrayList<>();
                for (int c = 0; c < resultColumn; c++) {
                    when.add(condition(grid, r, c, value(row.getCell(c))));
                }
                Object result = value(row.getCell(resultColumn));
                BigDecimal amount = result == null
                        ? missing(grid, r, resultColumn)
                        : decimal(grid, r, resultColumn, result);
                rows.add(new TableRow(when, amount == null ? BigDecimal.ZERO : amount));
            }
            return rows;
        }

        private String condition(Sheet grid, int r, int c, Object value) {
            switch (value) {
                case null -> cell(grid, r, c, "REQUIRED",
                        "cellule vide : écrivez « - » pour accepter toute valeur.",
                        "empty cell: write \"-\" to accept any value.");
                case Unusable.DATE -> cell(grid, r, c, "INVALID_TYPE",
                        "cellule au format date : saisissez la condition en texte.",
                        "date-formatted cell: enter the condition as text.");
                case Unusable.ERROR -> cell(grid, r, c, "INVALID_TYPE",
                        "cellule en erreur.", "cell in error.");
                default -> {
                    String text = text(value);
                    if (text.length() > DefinitionReader.MAX_EXPRESSION) {
                        cell(grid, r, c, "TOO_LONG",
                                DefinitionReader.MAX_EXPRESSION + " caractères au plus.",
                                DefinitionReader.MAX_EXPRESSION + " characters at most.");
                    }
                    return text;
                }
            }
            return "-";
        }

        private BigDecimal missing(Sheet sheet, int r, int c) {
            cell(sheet, r, c, "REQUIRED", "résultat manquant.", "missing result.");
            return null;
        }

        /** Nombre, ou texte numérique (espaces de milliers et virgule décimale admis), à 6 décimales au plus. */
        private BigDecimal decimal(Sheet sheet, int r, int c, Object value) {
            String plain = switch (value) {
                case BigDecimal number -> number.toPlainString();
                case String text -> text.replace(" ", "").replace("\u00A0", "").replace("\u202F", "").replace(',', '.');
                default -> "";
            };
            if (!DefinitionReader.SIGNED_DECIMAL.matcher(plain).matches()) {
                cell(sheet, r, c, "INVALID_FORMAT",
                        "nombre attendu, 6 décimales au plus (par exemple 125000 ou 1,15).",
                        "number expected, 6 decimals at most (for example 125000 or 1.15).");
                return null;
            }
            return new BigDecimal(plain);
        }

        private HitPolicy hitPolicy(Sheet properties) {
            Object value = value(cellAt(properties, 1, 1));
            if (value == null) {
                return null;
            }
            String name = text(value).strip();
            try {
                return HitPolicy.valueOf(name);
            } catch (IllegalArgumentException unknown) {
                cell(properties, 1, 1, "INVALID_VALUE",
                        "politique de résultat « " + name + " » inconnue : UNIQUE, FIRST ou SUM.",
                        "unknown hit policy \"" + name + "\": UNIQUE, FIRST or SUM.");
                return null;
            }
        }

        private void cell(Sheet sheet, int r, int c, String code, String fr, String en) {
            String address = new CellReference(r, c).formatAsString(false);
            violations.add(new FieldViolation(
                    "/workbook/" + workbook.getSheetIndex(sheet) + "/" + address,
                    code,
                    LocalizedMessage.of(
                            "Feuille « " + sheet.getSheetName() + " », cellule " + address + " : " + fr,
                            "Sheet \"" + sheet.getSheetName() + "\", cell " + address + ": " + en)));
        }

        private void sheet(Sheet sheet, int index, String code, String fr, String en) {
            violations.add(new FieldViolation(
                    "/workbook/" + index,
                    code,
                    LocalizedMessage.of(
                            "Feuille « " + sheet.getSheetName() + " » : " + fr,
                            "Sheet \"" + sheet.getSheetName() + "\": " + en)));
        }

        private static Cell cellAt(Sheet sheet, int r, int c) {
            Row row = sheet.getRow(r);
            return row == null ? null : row.getCell(c);
        }

        private static int lastFilled(Row row) {
            for (int c = row.getLastCellNum() - 1; c >= 0; c--) {
                if (value(row.getCell(c)) != null) {
                    return c;
                }
            }
            return -1;
        }

        private static boolean blank(Row row, int resultColumn) {
            for (int c = 0; c <= resultColumn; c++) {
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
         * Valeur d'une cellule : null si vide, texte, nombre ({@link BigDecimal}), booléen, ou {@link Unusable}.
         * Une formule vaut sa dernière valeur calculée.
         */
        private static Object value(Cell cell) {
            if (cell == null) {
                return null;
            }
            CellType type = cell.getCellType() == CellType.FORMULA ? cell.getCachedFormulaResultType() : cell.getCellType();
            return switch (type) {
                case STRING -> cell.getStringCellValue().isBlank() ? null : cell.getStringCellValue();
                case NUMERIC -> DateUtil.isCellDateFormatted(cell)
                        ? Unusable.DATE
                        : BigDecimal.valueOf(cell.getNumericCellValue()).stripTrailingZeros();
                case BOOLEAN -> cell.getBooleanCellValue();
                case ERROR -> Unusable.ERROR;
                default -> null;
            };
        }
    }
}
