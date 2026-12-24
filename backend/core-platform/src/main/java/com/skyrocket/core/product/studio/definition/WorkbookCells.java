package com.skyrocket.core.product.studio.definition;

import com.skyrocket.kernel.error.FieldViolation;
import com.skyrocket.kernel.error.LocalizedMessage;
import java.math.BigDecimal;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.CellType;
import org.apache.poi.ss.usermodel.DateUtil;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.ss.util.CellReference;

/** Lecture des cellules des classeurs de l'atelier (tables de décision, jeux de tests) et adresses des refus. */
final class WorkbookCells {

    /** Valeur d'une cellule qui n'est ni du texte, ni un nombre, ni un booléen. */
    enum Unusable {
        DATE,
        ERROR
    }

    private WorkbookCells() {}

    /**
     * Valeur d'une cellule : null si vide, texte, nombre ({@link BigDecimal}), booléen, ou {@link Unusable}.
     * Une formule vaut sa dernière valeur calculée.
     */
    static Object value(Cell cell) {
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

    static Cell cellAt(Sheet sheet, int r, int c) {
        Row row = sheet.getRow(r);
        return row == null ? null : row.getCell(c);
    }

    /** Index de la dernière cellule non vide de la ligne, -1 si elle est vide. */
    static int lastFilled(Row row) {
        for (int c = row.getLastCellNum() - 1; c >= 0; c--) {
            if (value(row.getCell(c)) != null) {
                return c;
            }
        }
        return -1;
    }

    /** Refus d'une cellule : pointeur {@code /workbook/{feuille}/{adresse}}, message qui cite feuille et cellule. */
    static FieldViolation cell(Workbook workbook, Sheet sheet, int r, int c, String code, String fr, String en) {
        String address = new CellReference(r, c).formatAsString(false);
        return new FieldViolation(
                "/workbook/" + workbook.getSheetIndex(sheet) + "/" + address,
                code,
                LocalizedMessage.of(
                        "Feuille « " + sheet.getSheetName() + " », cellule " + address + " : " + fr,
                        "Sheet \"" + sheet.getSheetName() + "\", cell " + address + ": " + en));
    }

    /** Refus d'une feuille entière : pointeur {@code /workbook/{feuille}}. */
    static FieldViolation sheet(Workbook workbook, Sheet sheet, String code, String fr, String en) {
        return new FieldViolation(
                "/workbook/" + workbook.getSheetIndex(sheet),
                code,
                LocalizedMessage.of(
                        "Feuille « " + sheet.getSheetName() + " » : " + fr,
                        "Sheet \"" + sheet.getSheetName() + "\": " + en));
    }
}
