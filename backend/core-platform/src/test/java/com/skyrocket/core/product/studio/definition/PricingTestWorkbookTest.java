package com.skyrocket.core.product.studio.definition;

import static com.skyrocket.core.product.studio.Fixtures.autoParticulierWithPricing;
import static com.skyrocket.core.product.studio.definition.DecisionTableWorkbookTest.grid;
import static com.skyrocket.core.product.studio.definition.DecisionTableWorkbookTest.open;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.skyrocket.kernel.error.BusinessException;
import com.skyrocket.kernel.error.ErrorCode;
import com.skyrocket.kernel.error.FieldViolation;
import java.util.ArrayList;
import java.util.List;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Workbook;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

class PricingTestWorkbookTest {

    static final Object[] HEADER = {
        "Code", "Formule", "Options", "puissanceFiscale", "energie", "zone", "valeurVenale", "antivol", "Prime RC",
        "Prime DEFENSE_RECOURS", "Total"
    };

    static ProductDefinition definition() {
        return DefinitionReader.read(autoParticulierWithPricing());
    }

    /** Définition de la fixture dont les jeux de tests sont remplacés par {@code tests}, relue. */
    static ProductDefinition withTests(ArrayNode tests) {
        ObjectNode json = autoParticulierWithPricing();
        ((ObjectNode) json.get("pricing")).set("tests", tests);
        return DefinitionReader.read(json);
    }

    static List<FieldViolation> violations(byte[] workbook) {
        List<FieldViolation> violations = new ArrayList<>();
        assertThatThrownBy(() -> PricingTestWorkbook.read(workbook, definition()))
                .isInstanceOfSatisfying(BusinessException.class, refused -> {
                    assertThat(refused.code()).isEqualTo(ErrorCode.VALIDATION_FAILED);
                    violations.addAll(refused.violations());
                });
        return violations;
    }

    static List<String> header(byte[] workbook) {
        List<String> header = new ArrayList<>();
        try (Workbook opened = open(workbook)) {
            Row row = opened.getSheetAt(0).getRow(0);
            for (int c = 0; c < row.getLastCellNum(); c++) {
                header.add(row.getCell(c).getStringCellValue());
            }
            header.addFirst(opened.getSheetName(0));
        } catch (java.io.IOException e) {
            throw new java.io.UncheckedIOException(e);
        }
        return header;
    }

    @Test
    void ecrire_puis_relire_rend_les_memes_jeux_de_tests() {
        ProductDefinition definition = definition();

        ArrayNode tests = PricingTestWorkbook.read(PricingTestWorkbook.write(definition, "fr"), definition);

        assertThat(tests).hasSize(3);
        assertThat(withTests(tests).pricing().tests()).isEqualTo(definition.pricing().tests());
        assertThat(tests.get(0).get("inputs").get("puissanceFiscale").isIntegralNumber()).isTrue();
        assertThat(tests.get(0).get("expected").get("total").asString()).isEqualTo("135000");
    }

    @Test
    void les_entetes_se_lisent_en_francais_ou_en_anglais() {
        ProductDefinition definition = definition();
        byte[] french = PricingTestWorkbook.write(definition, "fr");
        byte[] english = PricingTestWorkbook.write(definition, "en");

        assertThat(header(french)).containsExactly(
                "Devis", "Code", "Libellé (fr)", "Libellé (en)", "Formule", "Options", "puissanceFiscale", "energie",
                "zone", "valeurVenale", "antivol", "Prime RC", "Prime DEFENSE_RECOURS", "Prime BRIS_GLACES",
                "Prime VOL", "Prime DOMMAGES", "Total", "TTC", "Tolérance");
        assertThat(header(english)).containsExactly(
                "Quotes", "Code", "Label (fr)", "Label (en)", "Plan", "Options", "puissanceFiscale", "energie",
                "zone", "valeurVenale", "antivol", "Premium RC", "Premium DEFENSE_RECOURS", "Premium BRIS_GLACES",
                "Premium VOL", "Premium DOMMAGES", "Total", "All taxes", "Tolerance");
        assertThat(withTests(PricingTestWorkbook.read(english, definition)).pricing().tests())
                .isEqualTo(definition.pricing().tests());
    }

    @Test
    void une_colonne_inconnue_est_refusee_avec_sa_cellule() {
        List<FieldViolation> violations = violations(grid(
                new Object[] {"Code", "Formule", "puissanceFiscale", "energie", "zone", "valeurVenale", "antivol",
                    "cylindree", "Prime INCONNUE", "Total"},
                new Object[] {"T1", "TIERS", 7, "ESSENCE", "CONAKRY", 5000000, "FAUX", 125, 10, 135000}));

        assertThat(violations).extracting(FieldViolation::pointer)
                .containsExactly("/workbook/0/H1", "/workbook/0/I1");
        assertThat(violations).extracting(FieldViolation::code).containsOnly("INVALID_HEADER");
        assertThat(violations.get(0).message().in("fr")).contains("H1").contains("cylindree");
        assertThat(violations.get(1).message().in("en")).contains("INCONNUE");
    }

    @Test
    void une_valeur_de_mauvais_type_est_refusee_avec_sa_cellule() {
        List<FieldViolation> violations = violations(grid(
                HEADER,
                new Object[] {"T1", "TIERS", null, "sept", "ESSENCE", "CONAKRY", 5000000, "peut-être", 120000, 15000,
                    135000},
                new Object[] {"T2", "TIERS", null, 7, "ESSENCE", "CONAKRY", null, "NON", 120000, 15000, "beaucoup"}));

        assertThat(violations).extracting(FieldViolation::pointer)
                .containsExactly("/workbook/0/D2", "/workbook/0/H2", "/workbook/0/G3", "/workbook/0/K3");
        assertThat(violations).extracting(FieldViolation::code)
                .containsExactly("INVALID_TYPE", "INVALID_TYPE", "REQUIRED", "INVALID_FORMAT");
    }

    @Test
    void les_lignes_vides_sont_ignorees_et_les_options_se_separent_par_point_virgule() {
        ArrayNode tests = PricingTestWorkbook.read(grid(
                HEADER,
                new Object[] {"T1", "TIERS", null, 7, "ESSENCE", "CONAKRY", 5000000, "non", 120000, 15000, 135000},
                new Object[] {},
                new Object[] {"T2", "TIERS_PLUS", "VOL ; BRIS_GLACES", "5", "DIESEL", "INTERIEUR", 8000000, "Oui",
                    110000, null, 230000}), definition());

        assertThat(tests).hasSize(2);
        JsonNode second = tests.get(1);
        assertThat(second.get("options")).extracting(JsonNode::asString).containsExactly("VOL", "BRIS_GLACES");
        assertThat(second.get("inputs").get("puissanceFiscale").asInt()).isEqualTo(5);
        assertThat(second.get("inputs").get("antivol").asBoolean()).isTrue();
        assertThat(second.get("expected").get("coverages").has("DEFENSE_RECOURS")).isFalse();
        assertThat(tests.get(0).has("options")).isFalse();
        assertThat(tests.get(0).has("tolerance")).isFalse();
    }

    @Test
    void un_classeur_sans_colonne_code_total_ou_variable_est_refuse() {
        List<FieldViolation> violations = violations(grid(
                new Object[] {"Formule", "puissanceFiscale", "energie", "zone", "valeurVenale"},
                new Object[] {"TIERS", 7, "ESSENCE", "CONAKRY", 5000000}));

        assertThat(violations).extracting(FieldViolation::pointer).containsOnly("/workbook/0");
        assertThat(violations).extracting(FieldViolation::code).containsOnly("REQUIRED");
        assertThat(violations).extracting(violation -> violation.message().in("fr"))
                .anySatisfy(message -> assertThat(message).contains("« Code »"))
                .anySatisfy(message -> assertThat(message).contains("« Total »"))
                .anySatisfy(message -> assertThat(message).contains("antivol"));
    }

    @Test
    void un_code_de_test_en_double_est_refuse() {
        List<FieldViolation> violations = violations(grid(
                HEADER,
                new Object[] {"T1", "TIERS", null, 7, "ESSENCE", "CONAKRY", 5000000, "non", 120000, 15000, 135000},
                new Object[] {"T1", "TIERS", null, 8, "ESSENCE", "CONAKRY", 5000000, "non", 150000, 15000, 165000}));

        assertThat(violations).extracting(FieldViolation::pointer).containsExactly("/workbook/0/A3");
        assertThat(violations).extracting(FieldViolation::code).containsExactly("DUPLICATE");
    }

    @Test
    void un_nombre_calcule_par_le_tableur_est_arrondi_a_six_decimales() {
        ArrayNode tests = PricingTestWorkbook.read(grid(
                new Object[] {"Code", "Formule", "puissanceFiscale", "energie", "zone", "valeurVenale", "antivol",
                    "Total", "Tolérance"},
                new Object[] {"T1", "TIERS", 7, "ESSENCE", "CONAKRY", 5000000, "non", 135000.00000000003,
                    0.1 + 0.2}), definition());

        assertThat(tests.get(0).get("expected").get("total").asString()).isEqualTo("135000");
        assertThat(tests.get(0).get("tolerance").asString()).isEqualTo("0.3");
    }
}
