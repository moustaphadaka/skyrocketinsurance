package com.skyrocket.core.referential;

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
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.CellStyle;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.Test;

/** Classeur Excel d'une liste de référentiel : aller-retour, types des attributs, parents, liste et juridiction. */
class ReferentialWorkbookTest {

    static final CodeList TYPES = new CodeList(
            UUID.randomUUID(),
            "TEST_TYPES",
            new Labels("Types d'essai", "Test types"),
            null,
            null,
            List.of(
                    new Attribute("note", AttributeType.TEXT, new Labels("Note", "Note"), false),
                    new Attribute("power", AttributeType.NUMBER, new Labels("Puissance", "Power"), false),
                    new Attribute("since", AttributeType.DATE, new Labels("Depuis", "Since"), false),
                    new Attribute("active", AttributeType.BOOLEAN, new Labels("Actif", "Active"), false)),
            List.of(new Scope("GN", ValidationStatus.VALIDATED, "Arrêté n° 1 de 2027", 3, 2)));

    static final CodeList DIVISIONS = new CodeList(
            UUID.randomUUID(),
            "TEST_DIVISIONS",
            new Labels("Divisions", "Divisions"),
            null,
            "TEST_DIVISIONS",
            List.of(new Attribute("level", AttributeType.TEXT, new Labels("Niveau", "Level"), true)),
            List.of());

    static final CodeList MODELS = new CodeList(
            UUID.randomUUID(), "TEST_MODELS", new Labels("Modèles", "Models"), null, "TEST_MAKES", List.of(), List.of());

    static CodeListItem item(String code, String parent, Map<String, Object> attributes, int rank) {
        return new CodeListItem(code, "GN", parent, new Labels(code + " fr", code + " en"), attributes, null, null, rank);
    }

    static final List<CodeListItem> TYPE_ITEMS = List.of(
            new CodeListItem(
                    "VP",
                    "GN",
                    null,
                    new Labels("Véhicule particulier", "Passenger car"),
                    Map.of("note", "carte grise", "power", new BigDecimal("7"), "since", "2027-01-01", "active", true),
                    LocalDate.of(2027, 1, 1),
                    LocalDate.of(2027, 12, 31),
                    10),
            new CodeListItem(
                    "MOTO",
                    "GN",
                    null,
                    new Labels("Motocyclette", "Motorcycle"),
                    Map.of("power", new BigDecimal("1.5")),
                    null,
                    null,
                    20));

    static final List<CodeListItem> DIVISION_ITEMS = List.of(
            item("R-1", null, Map.of("level", "REGION"), 10),
            item("P-1", "R-1", Map.of("level", "PREFECTURE"), 20),
            item("P-2", "R-1", Map.of("level", "PREFECTURE"), 30));

    static byte[] edit(byte[] bytes, Consumer<Workbook> change) {
        try (Workbook workbook = new XSSFWorkbook(new ByteArrayInputStream(bytes));
                ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            change.accept(workbook);
            workbook.write(out);
            return out.toByteArray();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    static Cell cell(Workbook workbook, int sheet, int row, int column) {
        Sheet grid = workbook.getSheetAt(sheet);
        Row line = grid.getRow(row) == null ? grid.createRow(row) : grid.getRow(row);
        return line.getCell(column) == null ? line.createCell(column) : line.getCell(column);
    }

    static void dateIn(Workbook workbook, Cell cell, LocalDate date) {
        CellStyle style = workbook.createCellStyle();
        style.setDataFormat(workbook.getCreationHelper().createDataFormat().getFormat("yyyy-mm-dd"));
        cell.setCellValue(date);
        cell.setCellStyle(style);
    }

    static List<FieldViolation> violations(CodeList list, String jurisdiction, byte[] bytes, Set<String> parents) {
        List<FieldViolation> violations = new ArrayList<>();
        assertThatThrownBy(() -> ReferentialWorkbook.read(list, jurisdiction, bytes, parents))
                .isInstanceOfSatisfying(BusinessException.class, refused -> {
                    assertThat(refused.code()).isEqualTo(ErrorCode.VALIDATION_FAILED);
                    violations.addAll(refused.violations());
                });
        return violations;
    }

    static List<String> pointers(CodeList list, byte[] bytes) {
        return violations(list, "GN", bytes, Set.of()).stream()
                .map(violation -> violation.pointer() + " " + violation.code())
                .toList();
    }

    @Test
    void l_export_puis_l_import_rendent_les_memes_elements() {
        byte[] bytes = ReferentialWorkbook.write(TYPES, "GN", TYPE_ITEMS, "fr");

        ReferentialWorkbook.Sheet sheet = ReferentialWorkbook.read(TYPES, "GN", bytes, Set.of());

        assertThat(sheet.list()).isEqualTo("TEST_TYPES");
        assertThat(sheet.jurisdiction()).isEqualTo("GN");
        assertThat(sheet.status()).isEqualTo(ValidationStatus.VALIDATED);
        assertThat(sheet.source()).isEqualTo("Arrêté n° 1 de 2027");
        assertThat(sheet.items()).containsExactlyElementsOf(TYPE_ITEMS);
    }

    @Test
    void les_feuilles_et_les_entetes_suivent_la_langue() throws IOException {
        try (Workbook english = new XSSFWorkbook(new ByteArrayInputStream(
                        ReferentialWorkbook.write(TYPES, "GN", TYPE_ITEMS, "en")));
                Workbook french = new XSSFWorkbook(new ByteArrayInputStream(
                        ReferentialWorkbook.write(TYPES, "GN", TYPE_ITEMS, "fr")))) {
            assertThat(english.getSheetName(0)).isEqualTo("Items");
            assertThat(english.getSheetName(1)).isEqualTo("Properties");
            assertThat(cell(english, 0, 0, 2).getStringCellValue()).isEqualTo("Label (French)");
            assertThat(cell(english, 0, 0, 5).getStringCellValue()).isEqualTo("Power");
            assertThat(french.getSheetName(0)).isEqualTo("Éléments");
            assertThat(french.getSheetName(1)).isEqualTo("Propriétés");
            assertThat(cell(french, 0, 0, 2).getStringCellValue()).isEqualTo("Libellé (français)");
            assertThat(cell(french, 0, 0, 8).getStringCellValue()).isEqualTo("Valide du");
            assertThat(cell(french, 1, 0, 1).getStringCellValue()).isEqualTo("TEST_TYPES");
        }
    }

    @Test
    void un_nombre_ou_une_date_saisis_en_texte_sont_refuses_cellule_par_cellule() {
        byte[] bytes = edit(ReferentialWorkbook.write(TYPES, "GN", TYPE_ITEMS, "fr"), workbook -> {
            cell(workbook, 0, 1, 5).setCellValue("sept");
            cell(workbook, 0, 2, 6).setCellValue("2027-01-01");
            cell(workbook, 0, 2, 7).setCellValue("oui");
        });

        assertThat(pointers(TYPES, bytes))
                .containsExactly("/workbook/0/F2 INVALID_TYPE", "/workbook/0/G3 INVALID_TYPE", "/workbook/0/H3 INVALID_TYPE");
    }

    @Test
    void une_date_pour_un_attribut_texte_est_refusee() {
        byte[] bytes = edit(ReferentialWorkbook.write(TYPES, "GN", TYPE_ITEMS, "fr"),
                workbook -> dateIn(workbook, cell(workbook, 0, 1, 4), LocalDate.of(2027, 3, 1)));

        List<FieldViolation> violations = violations(TYPES, "GN", bytes, Set.of());
        assertThat(violations).extracting(FieldViolation::pointer).containsExactly("/workbook/0/E2");
        assertThat(violations.getFirst().message().in("fr")).contains("Éléments", "E2");
    }

    @Test
    void un_code_en_double_absent_ou_mal_forme_est_refuse() {
        byte[] bytes = edit(ReferentialWorkbook.write(DIVISIONS, "GN", DIVISION_ITEMS, "fr"), workbook -> {
            cell(workbook, 0, 2, 0).setCellValue("R-1");
            cell(workbook, 0, 3, 0).setCellValue("p 2");
        });
        byte[] blank = edit(ReferentialWorkbook.write(DIVISIONS, "GN", DIVISION_ITEMS, "fr"),
                workbook -> cell(workbook, 0, 2, 0).setBlank());

        assertThat(pointers(DIVISIONS, bytes)).contains("/workbook/0/A3 DUPLICATE", "/workbook/0/A4 INVALID_FORMAT");
        assertThat(pointers(DIVISIONS, blank)).contains("/workbook/0/A3 REQUIRED");
    }

    @Test
    void un_libelle_ou_un_attribut_obligatoire_vide_est_refuse() {
        byte[] bytes = edit(ReferentialWorkbook.write(DIVISIONS, "GN", DIVISION_ITEMS, "fr"), workbook -> {
            cell(workbook, 0, 1, 3).setBlank();
            cell(workbook, 0, 2, 4).setBlank();
        });

        assertThat(pointers(DIVISIONS, bytes)).containsExactly("/workbook/0/D2 REQUIRED", "/workbook/0/E3 REQUIRED");
    }

    @Test
    void un_parent_absent_de_la_hierarchie_est_refuse() {
        byte[] bytes = edit(ReferentialWorkbook.write(DIVISIONS, "GN", DIVISION_ITEMS, "fr"),
                workbook -> cell(workbook, 0, 3, 1).setCellValue("R-9"));

        assertThat(pointers(DIVISIONS, bytes)).containsExactly("/workbook/0/B4 UNKNOWN_PARENT");
    }

    @Test
    void un_cycle_de_la_hierarchie_est_refuse() {
        byte[] bytes = edit(ReferentialWorkbook.write(DIVISIONS, "GN", DIVISION_ITEMS, "fr"), workbook -> {
            cell(workbook, 0, 1, 1).setCellValue("P-2");
            cell(workbook, 0, 3, 1).setCellValue("P-2");
        });

        assertThat(pointers(DIVISIONS, bytes)).contains("/workbook/0/B2 CYCLE", "/workbook/0/B4 CYCLE");
    }

    @Test
    void le_parent_d_une_liste_rattachee_doit_exister_dans_la_liste_parente() {
        List<CodeListItem> models = List.of(item("COROLLA", "TOYOTA", Map.of(), 10), item("FOCUS", "FORD", Map.of(), 20));
        byte[] bytes = ReferentialWorkbook.write(MODELS, "GN", models, "fr");

        assertThat(violations(MODELS, "GN", bytes, Set.of("TOYOTA")))
                .extracting(violation -> violation.pointer() + " " + violation.code())
                .containsExactly("/workbook/0/B3 UNKNOWN_PARENT");
        assertThat(ReferentialWorkbook.read(MODELS, "GN", bytes, Set.of("TOYOTA", "FORD")).items())
                .containsExactlyElementsOf(models);
    }

    @Test
    void un_parent_dans_une_liste_sans_parent_est_refuse() {
        byte[] bytes = edit(ReferentialWorkbook.write(TYPES, "GN", TYPE_ITEMS, "fr"),
                workbook -> cell(workbook, 0, 1, 1).setCellValue("VP"));

        assertThat(pointers(TYPES, bytes)).containsExactly("/workbook/0/B2 UNEXPECTED");
    }

    @Test
    void une_periode_inversee_est_refusee() {
        byte[] bytes = edit(ReferentialWorkbook.write(TYPES, "GN", TYPE_ITEMS, "fr"),
                workbook -> dateIn(workbook, cell(workbook, 0, 1, 9), LocalDate.of(2026, 6, 30)));

        assertThat(pointers(TYPES, bytes)).containsExactly("/workbook/0/J2 INVALID_RANGE");
    }

    @Test
    void le_classeur_d_une_autre_liste_ou_d_une_autre_juridiction_est_refuse() {
        byte[] bytes = ReferentialWorkbook.write(TYPES, "GN", TYPE_ITEMS, "fr");
        CodeList other = new CodeList(UUID.randomUUID(), "TEST_OTHER", TYPES.label(), null, null, TYPES.attributes(),
                List.of());

        assertThat(violations(TYPES, "SN", bytes, Set.of()))
                .extracting(violation -> violation.pointer() + " " + violation.code())
                .containsExactly("/workbook/1/B2 OTHER_JURISDICTION");
        assertThat(violations(other, "GN", bytes, Set.of()))
                .extracting(violation -> violation.pointer() + " " + violation.code())
                .containsExactly("/workbook/1/B1 OTHER_LIST");
    }

    @Test
    void la_feuille_des_proprietes_est_obligatoire_et_son_statut_controle() {
        byte[] withoutProperties = edit(ReferentialWorkbook.write(TYPES, "GN", TYPE_ITEMS, "fr"),
                workbook -> workbook.removeSheetAt(1));
        byte[] unknownStatus = edit(ReferentialWorkbook.write(TYPES, "GN", TYPE_ITEMS, "fr"),
                workbook -> cell(workbook, 1, 2, 1).setCellValue("OK"));
        byte[] blankStatus = edit(ReferentialWorkbook.write(TYPES, "GN", TYPE_ITEMS, "fr"), workbook -> {
            cell(workbook, 1, 2, 1).setBlank();
            cell(workbook, 1, 3, 1).setBlank();
        });

        assertThat(pointers(TYPES, withoutProperties)).containsExactly("/workbook/1 REQUIRED");
        assertThat(pointers(TYPES, unknownStatus)).containsExactly("/workbook/1/B3 INVALID_VALUE");
        ReferentialWorkbook.Sheet sheet = ReferentialWorkbook.read(TYPES, "GN", blankStatus, Set.of());
        assertThat(sheet.status()).isEqualTo(ValidationStatus.TO_VALIDATE);
        assertThat(sheet.source()).isNull();
    }

    @Test
    void les_lignes_vides_sont_ignorees_et_les_rangs_renumerotes() {
        byte[] bytes = edit(ReferentialWorkbook.write(DIVISIONS, "GN", DIVISION_ITEMS, "fr"), workbook -> {
            workbook.getSheetAt(0).shiftRows(2, 3, 1);
        });

        assertThat(ReferentialWorkbook.read(DIVISIONS, "GN", bytes, Set.of()).items())
                .extracting(CodeListItem::code, CodeListItem::rank)
                .containsExactly(
                        org.assertj.core.groups.Tuple.tuple("R-1", 10),
                        org.assertj.core.groups.Tuple.tuple("P-1", 20),
                        org.assertj.core.groups.Tuple.tuple("P-2", 30));
    }
}
