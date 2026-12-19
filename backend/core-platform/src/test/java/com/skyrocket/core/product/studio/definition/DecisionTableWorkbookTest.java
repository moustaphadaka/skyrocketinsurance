package com.skyrocket.core.product.studio.definition;

import static com.skyrocket.core.product.studio.Fixtures.autoParticulierWithPricing;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.skyrocket.kernel.error.BusinessException;
import com.skyrocket.kernel.error.ErrorCode;
import com.skyrocket.kernel.error.FieldViolation;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.CellStyle;
import org.apache.poi.ss.usermodel.CellType;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.Test;

class DecisionTableWorkbookTest {

    static DecisionTable table(int index) {
        return DefinitionReader.read(autoParticulierWithPricing()).pricing().tables().get(index);
    }

    static Workbook open(byte[] bytes) {
        try {
            return new XSSFWorkbook(new ByteArrayInputStream(bytes));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    static byte[] bytes(Workbook workbook) {
        try (workbook; ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            workbook.write(out);
            return out.toByteArray();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** Classeur d'une seule feuille, la grille : chaque ligne est une liste de valeurs (texte, nombre ou null). */
    static byte[] grid(Object[]... rows) {
        return grid(sheet -> {}, rows);
    }

    static byte[] grid(Consumer<Sheet> adjust, Object[]... rows) {
        Workbook workbook = new XSSFWorkbook();
        Sheet sheet = workbook.createSheet("T");
        for (int r = 0; r < rows.length; r++) {
            Row row = sheet.createRow(r);
            for (int c = 0; c < rows[r].length; c++) {
                Object value = rows[r][c];
                if (value instanceof String text) {
                    row.createCell(c).setCellValue(text);
                } else if (value instanceof Number number) {
                    row.createCell(c).setCellValue(number.doubleValue());
                }
            }
        }
        adjust.accept(sheet);
        return bytes(workbook);
    }

    static List<FieldViolation> violations(byte[] workbook) {
        List<FieldViolation> violations = new ArrayList<>();
        assertThatThrownBy(() -> DecisionTableWorkbook.read(workbook))
                .isInstanceOfSatisfying(BusinessException.class, refused -> {
                    assertThat(refused.code()).isEqualTo(ErrorCode.VALIDATION_FAILED);
                    violations.addAll(refused.violations());
                });
        return violations;
    }

    static List<String> pointers(byte[] workbook) {
        return violations(workbook).stream().map(FieldViolation::pointer).toList();
    }

    @Test
    void l_export_puis_l_import_rendent_la_meme_table() {
        TableSheet sheet = DecisionTableWorkbook.read(DecisionTableWorkbook.write(table(0), "fr"));

        assertThat(sheet.code()).isEqualTo("RC_BASE");
        assertThat(sheet.hitPolicy()).isEqualTo(HitPolicy.UNIQUE);
        assertThat(sheet.hasProperties()).isTrue();
        assertThat(sheet.defaultResult()).isNull();
        assertThat(sheet.inputs()).containsExactly("puissanceFiscale", "energie");
        assertThat(sheet.rows()).hasSize(3);
        assertThat(sheet.rows().get(0).when()).containsExactly("[1..8[", "ESSENCE");
        assertThat(sheet.rows().get(2).when()).containsExactly(">= 8", "-");
        assertThat(sheet.rows().stream().map(TableRow::result).map(BigDecimal::toPlainString))
                .containsExactly("100000", "110000", "150000");
    }

    @Test
    void l_export_nomme_les_feuilles_et_l_en_tete_dans_la_langue_demandee() throws IOException {
        try (Workbook english = open(DecisionTableWorkbook.write(table(0), "en"))) {
            Sheet grid = english.getSheetAt(0);
            assertThat(grid.getSheetName()).isEqualTo("RC_BASE");
            assertThat(grid.getRow(0).getCell(0).getStringCellValue()).isEqualTo("puissanceFiscale");
            assertThat(grid.getRow(0).getCell(1).getStringCellValue()).isEqualTo("energie");
            assertThat(grid.getRow(0).getCell(2).getStringCellValue()).isEqualTo("Result");
            assertThat(grid.getRow(3).getCell(2).getCellType()).isEqualTo(CellType.NUMERIC);
            assertThat(grid.getRow(3).getCell(2).getNumericCellValue()).isEqualTo(150000d);
            assertThat(grid.getRow(1).getCell(0).getCellType()).isEqualTo(CellType.STRING);
            Sheet properties = english.getSheetAt(1);
            assertThat(properties.getSheetName()).isEqualTo("Properties");
            assertThat(properties.getRow(0).getCell(1).getStringCellValue()).isEqualTo("RC_BASE");
            assertThat(properties.getRow(1).getCell(0).getStringCellValue()).isEqualTo("Hit policy");
            assertThat(properties.getRow(1).getCell(1).getStringCellValue()).isEqualTo("UNIQUE");
        }
        try (Workbook french = open(DecisionTableWorkbook.write(table(0), "fr"))) {
            assertThat(french.getSheetAt(0).getRow(0).getCell(2).getStringCellValue()).isEqualTo("Résultat");
            assertThat(french.getSheetAt(1).getSheetName()).isEqualTo("Propriétés");
            assertThat(french.getSheetAt(1).getRow(1).getCell(0).getStringCellValue())
                    .isEqualTo("Politique de résultat");
        }
    }

    @Test
    void un_resultat_decimal_garde_ses_decimales() {
        TableSheet sheet = DecisionTableWorkbook.read(DecisionTableWorkbook.write(table(1), "fr"));

        assertThat(sheet.hitPolicy()).isEqualTo(HitPolicy.FIRST);
        assertThat(sheet.rows().stream().map(TableRow::result).map(BigDecimal::toPlainString))
                .containsExactly("0.01", "0.015");
    }

    @Test
    void un_nombre_saisi_en_condition_se_lit_sans_decimale() {
        TableSheet sheet = DecisionTableWorkbook.read(grid(
                new Object[] {"puissanceFiscale", "Résultat"},
                new Object[] {7, "1,5"},
                new Object[] {"> 7", "120 000"}));

        assertThat(sheet.hasProperties()).isFalse();
        assertThat(sheet.rows().get(0).when()).containsExactly("7");
        assertThat(sheet.rows().get(0).result()).isEqualByComparingTo("1.5");
        assertThat(sheet.rows().get(1).result()).isEqualByComparingTo("120000");
    }

    @Test
    void une_condition_vide_est_refusee_avec_son_adresse() {
        List<FieldViolation> violations = violations(grid(
                new Object[] {"puissanceFiscale", "energie", "Résultat"},
                new Object[] {"7", "ESSENCE", 100000},
                new Object[] {"8", null, 110000}));

        assertThat(violations).extracting(FieldViolation::pointer).containsExactly("/workbook/0/B3");
        assertThat(violations.getFirst().message().in("fr")).contains("B3").contains("« - »");
        assertThat(violations.getFirst().message().in("en")).contains("B3");
    }

    @Test
    void une_cellule_au_format_date_est_refusee() {
        byte[] workbook = grid(sheet -> {
            Workbook book = sheet.getWorkbook();
            CellStyle date = book.createCellStyle();
            date.setDataFormat(book.getCreationHelper().createDataFormat().getFormat("dd/mm/yyyy"));
            Cell cell = sheet.getRow(1).createCell(0);
            cell.setCellValue(LocalDate.of(2026, 1, 5));
            cell.setCellStyle(date);
        }, new Object[] {"puissanceFiscale", "Résultat"}, new Object[] {null, 100000});

        assertThat(pointers(workbook)).containsExactly("/workbook/0/A2");
    }

    @Test
    void une_formule_se_lit_par_sa_valeur_calculee() {
        byte[] workbook = grid(sheet -> {
            Cell cell = sheet.getRow(1).createCell(1);
            cell.setCellFormula("100000*2");
            sheet.getWorkbook().getCreationHelper().createFormulaEvaluator().evaluateFormulaCell(cell);
        }, new Object[] {"puissanceFiscale", "Résultat"}, new Object[] {"-"});

        assertThat(DecisionTableWorkbook.read(workbook).rows().getFirst().result()).isEqualByComparingTo("200000");
    }

    @Test
    void les_lignes_vides_sont_ignorees() {
        byte[] workbook = grid(sheet -> sheet.createRow(2).createCell(0).setBlank(),
                new Object[] {"puissanceFiscale", "Résultat"},
                new Object[] {"< 8", 100000},
                new Object[] {},
                new Object[] {">= 8", 150000});

        assertThat(DecisionTableWorkbook.read(workbook).rows()).hasSize(2);
    }

    @Test
    void un_resultat_illisible_ou_trop_precis_est_refuse() {
        assertThat(pointers(grid(
                        new Object[] {"puissanceFiscale", "Résultat"},
                        new Object[] {"< 8", "abc"},
                        new Object[] {">= 8", 0.1234567})))
                .containsExactly("/workbook/0/B2", "/workbook/0/B3");
    }

    @Test
    void l_en_tete_doit_finir_par_le_resultat() {
        assertThat(pointers(grid(
                        new Object[] {"puissanceFiscale", "energie", "prime"},
                        new Object[] {"7", "ESSENCE", 100000})))
                .containsExactly("/workbook/0/C1");
    }

    @Test
    void des_entrees_en_double_ou_mal_nommees_sont_refusees() {
        assertThat(pointers(grid(
                        new Object[] {"energie", "energie", "Résultat"},
                        new Object[] {"ESSENCE", "-", 100000})))
                .containsExactly("/workbook/0/B1");
        assertThat(pointers(grid(new Object[] {"Energie", "Result"}, new Object[] {"ESSENCE", 100000})))
                .containsExactly("/workbook/0/A1");
    }

    @Test
    void trop_de_lignes_ou_d_entrees_sont_refusees() {
        Object[][] rows = new Object[1002][];
        rows[0] = new Object[] {"puissanceFiscale", "Résultat"};
        for (int i = 1; i < rows.length; i++) {
            rows[i] = new Object[] {String.valueOf(i), 1000};
        }
        assertThat(pointers(grid(rows))).containsExactly("/workbook/0");

        Object[] header = new Object[10];
        Object[] rule = new Object[10];
        for (int i = 0; i < 9; i++) {
            header[i] = "entree" + (char) ('A' + i);
            rule[i] = "-";
        }
        header[9] = "Résultat";
        rule[9] = 1;
        assertThat(pointers(grid(header, rule))).containsExactly("/workbook/0");
    }

    @Test
    void un_fichier_qui_n_est_pas_un_classeur_est_refuse() {
        assertThat(pointers("pas un classeur".getBytes(StandardCharsets.UTF_8))).containsExactly("/workbook");
    }

    @Test
    void une_bombe_zip_est_refusee_sans_tout_decompresser() throws IOException {
        ByteArrayOutputStream bomb = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(bomb)) {
            zip.putNextEntry(new ZipEntry("[Content_Types].xml"));
            zip.write("<Types xmlns=\"http://schemas.openxmlformats.org/package/2006/content-types\"/>"
                    .getBytes(StandardCharsets.UTF_8));
            zip.putNextEntry(new ZipEntry("xl/worksheets/sheet1.xml"));
            byte[] spaces = new byte[1024 * 1024];
            java.util.Arrays.fill(spaces, (byte) ' ');
            for (int i = 0; i < 200; i++) {
                zip.write(spaces);
            }
        }
        assertThat(bomb.size()).isLessThan(DecisionTableWorkbook.MAX_BYTES);

        assertThat(pointers(bomb.toByteArray())).containsExactly("/workbook");
    }

    /**
     * Classeur valide de moins de 200 Kio dont la feuille se décompresse en 8 Mio, avec un taux de compression
     * (≈ 1,5 %) que le contrôle d'Apache POI accepte : sa lecture en DOM coûterait plus de 150 Mio de mémoire.
     */
    @Test
    void un_classeur_qui_se_decompresse_au_dela_de_4_Mio_est_refuse_avant_lecture() throws IOException {
        ByteArrayOutputStream base = new ByteArrayOutputStream();
        try (Workbook workbook = new XSSFWorkbook()) {
            workbook.createSheet("T").createRow(0).createCell(0).setCellValue("x");
            workbook.write(base);
        }
        java.util.Random random = new java.util.Random(1);
        ByteArrayOutputStream inflating = new ByteArrayOutputStream();
        try (java.util.zip.ZipInputStream in = new java.util.zip.ZipInputStream(new ByteArrayInputStream(base.toByteArray()));
                ZipOutputStream zip = new ZipOutputStream(inflating)) {
            for (ZipEntry entry; (entry = in.getNextEntry()) != null; ) {
                zip.putNextEntry(new ZipEntry(entry.getName()));
                if (entry.getName().equals("xl/worksheets/sheet1.xml")) {
                    zip.write(("<?xml version=\"1.0\" encoding=\"UTF-8\"?><worksheet xmlns=\""
                            + "http://schemas.openxmlformats.org/spreadsheetml/2006/main\"><sheetData>")
                            .getBytes(StandardCharsets.UTF_8));
                    for (int r = 1; r <= 24_000; r++) {
                        StringBuilder row = new StringBuilder("<row r=\"").append(r).append("\">");
                        for (int c = 0; c < 9; c++) {
                            row.append("<c t=\"inlineStr\"><is><t>").append(c == 0 ? random.nextInt(10) : 1)
                                    .append("</t></is></c>");
                        }
                        zip.write(row.append("</row>").toString().getBytes(StandardCharsets.UTF_8));
                    }
                    zip.write("</sheetData></worksheet>".getBytes(StandardCharsets.UTF_8));
                } else {
                    in.transferTo(zip);
                }
            }
        }
        assertThat(inflating.size()).isLessThan(200 * 1024);

        assertThat(violations(inflating.toByteArray()))
                .extracting(FieldViolation::pointer, FieldViolation::code)
                .containsExactly(org.assertj.core.groups.Tuple.tuple("/workbook", "TOO_LARGE"));
    }

    @Test
    void un_classeur_sans_feuille_des_proprietes_laisse_politique_et_defaut_nuls() {
        TableSheet sheet = DecisionTableWorkbook.read(grid(
                new Object[] {"antivol", "Result"}, new Object[] {"true", 0.01}));

        assertThat(sheet.hasProperties()).isFalse();
        assertThat(sheet.code()).isNull();
        assertThat(sheet.hitPolicy()).isNull();
        assertThat(sheet.defaultResult()).isNull();
    }

    @Test
    void une_politique_inconnue_est_refusee() {
        Workbook workbook = open(DecisionTableWorkbook.write(table(0), "fr"));
        workbook.getSheetAt(1).getRow(1).getCell(1).setCellValue("PRIORITY");

        assertThat(pointers(bytes(workbook))).containsExactly("/workbook/1/B2");
    }

    @Test
    void un_resultat_par_defaut_se_lit_dans_les_proprietes() {
        Workbook workbook = open(DecisionTableWorkbook.write(table(0), "fr"));
        workbook.getSheetAt(1).getRow(2).createCell(1).setCellValue(90000d);

        assertThat(DecisionTableWorkbook.read(bytes(workbook)).defaultResult()).isEqualByComparingTo("90000");
    }
}
