package com.skyrocket.core.product.studio.pricing;

import static com.skyrocket.core.product.studio.Fixtures.autoParticulierWithPricing;
import static com.skyrocket.core.product.studio.Fixtures.pricingStep;
import static com.skyrocket.core.product.studio.Fixtures.pricingTable;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;

import com.skyrocket.core.product.studio.Fixtures;
import com.skyrocket.core.product.studio.checks.Finding;
import com.skyrocket.core.product.studio.definition.DefinitionReader;
import com.skyrocket.core.referential.JurisdictionPack;
import com.skyrocket.core.referential.TestPacks;
import com.skyrocket.kernel.money.CurrencyCode;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

class PricingCompilerTest {

    static CompiledPricing compile(ObjectNode json) {
        return compile(json, "AUTOMOBILE", null);
    }

    static CompiledPricing compile(ObjectNode json, String lineOfBusiness, JurisdictionPack pack) {
        return PricingCompiler.compile(DefinitionReader.read(json), context(lineOfBusiness, pack));
    }

    static PricingContext context(String lineOfBusiness, JurisdictionPack pack) {
        return new PricingContext(CurrencyCode.GNF, lineOfBusiness, "GN", LocalDate.parse("2026-12-19"), pack);
    }

    /** Remplace le plancher fixe de la RC (étape 3) par le tarif minimum RC du pack. */
    static ObjectNode withPackFloor(ObjectNode json) {
        pricingStep(json, 0, 3).remove("minimum");
        pricingStep(json, 0, 3).put("source", "JURISDICTION_PACK");
        return json;
    }

    static List<String> messages(CompiledPricing compiled, String pointer, String language) {
        return compiled.findings().stream()
                .filter(finding -> finding.pointer().equals(pointer))
                .map(finding -> finding.message().in(language))
                .toList();
    }

    static Map<String, Object> vehicle(double power, String fuel) {
        return Map.of("puissanceFiscale", power, "energie", fuel, "zone", "CONAKRY", "valeurVenale", 1.0e7, "antivol", false);
    }

    static ArrayNode rows(ObjectNode json, int table) {
        return (ArrayNode) pricingTable(json, table).get("rows");
    }

    static Finding only(CompiledPricing compiled) {
        assertThat(compiled.findings()).hasSize(1);
        return compiled.findings().getFirst();
    }

    @Test
    void le_modele_auto_particulier_compile_sans_constat() {
        CompiledPricing compiled = compile(autoParticulierWithPricing());

        assertThat(compiled.findings()).isEmpty();
        assertThat(compiled.executable()).isTrue();
        assertThat(compiled.tables()).containsOnlyKeys("RC_BASE", "TAUX_VOL");
        assertThat(compiled.steps()).containsOnlyKeys("RC", "DEFENSE_RECOURS", "BRIS_GLACES", "VOL", "DOMMAGES");
        assertThat(compiled.steps().get("RC")).hasSize(4);
    }

    @Test
    void une_table_unique_rend_sa_seule_ligne() {
        CompiledTable table = compile(autoParticulierWithPricing()).tables().get("RC_BASE");

        CompiledTable.Lookup lookup = table.lookup(vehicle(7, "DIESEL"));

        assertThat(lookup.result()).isEqualTo(110000.0);
        assertThat(lookup.rows()).containsExactly(1);
    }

    @Test
    void une_table_unique_dont_deux_lignes_s_appliquent_echoue_en_les_nommant() {
        ObjectNode json = autoParticulierWithPricing();
        ((ArrayNode) rows(json, 0).get(2).get("when")).set(1, "ESSENCE, DIESEL");
        ((ArrayNode) rows(json, 0).get(2).get("when")).set(0, ">= 5");
        CompiledTable table = compile(json).tables().get("RC_BASE");

        PricingFailure failure = catchThrowableOfType(PricingFailure.class, () -> table.lookup(vehicle(7, "ESSENCE")));

        assertThat(failure.pointer()).isEqualTo("/pricing/tables/0");
        assertThat(failure.message().in("fr")).contains("RC_BASE").contains("1 et 3");
        assertThat(failure.message().in("en")).contains("RC_BASE").contains("1 and 3");
    }

    @Test
    void sans_ligne_applicable_la_table_rend_son_defaut_ou_echoue() {
        ObjectNode json = autoParticulierWithPricing();
        rows(json, 0).remove(2);
        PricingFailure failure = catchThrowableOfType(
                PricingFailure.class, () -> compile(json).tables().get("RC_BASE").lookup(vehicle(10, "ESSENCE")));
        assertThat(failure.message().in("fr")).contains("RC_BASE").contains("aucune ligne");

        pricingTable(json, 0).put("default", "90000");
        CompiledTable.Lookup lookup = compile(json).tables().get("RC_BASE").lookup(vehicle(10, "ESSENCE"));
        assertThat(lookup.result()).isEqualTo(90000.0);
        assertThat(lookup.rows()).isEmpty();
    }

    @Test
    void la_politique_first_rend_la_premiere_ligne_et_sum_la_somme() {
        ObjectNode json = autoParticulierWithPricing();
        CompiledTable first = compile(json).tables().get("TAUX_VOL");
        assertThat(first.lookup(Map.of("antivol", true)).rows()).containsExactly(0);
        assertThat(first.lookup(Map.of("antivol", true)).result()).isEqualTo(0.01);

        pricingTable(json, 1).put("hitPolicy", "SUM");
        CompiledTable.Lookup sum = compile(json).tables().get("TAUX_VOL").lookup(Map.of("antivol", true));
        assertThat(sum.rows()).containsExactly(0, 1);
        assertThat(sum.result()).isEqualTo(0.025, org.assertj.core.data.Offset.offset(1e-12));
    }

    @Test
    void un_entier_dans_une_multiplication_decimale_est_signale_avec_un_conseil() {
        ObjectNode json = autoParticulierWithPricing();
        pricingStep(json, 0, 1).put("expression", "base * 2");

        Finding finding = only(compile(json));

        assertThat(finding.pointer()).isEqualTo("/pricing/coverages/0/steps/1/expression");
        assertThat(finding.message().in("fr")).contains("colonne").contains("2.0");
        assertThat(finding.message().in("en")).contains("column").contains("2.0");
    }

    @Test
    void une_condition_qui_n_est_pas_booleenne_est_signalee() {
        ObjectNode json = autoParticulierWithPricing();
        ((ObjectNode) pricingStep(json, 0, 2).get("factors").get(0)).put("when", "valeurVenale * 1.0");

        Finding finding = only(compile(json));

        assertThat(finding.pointer()).isEqualTo("/pricing/coverages/0/steps/2/factors/0/when");
        assertThat(finding.message().in("en")).contains("bool");
    }

    @Test
    void une_variable_inconnue_est_signalee() {
        ObjectNode json = autoParticulierWithPricing();
        pricingStep(json, 3, 1).put("expression", "valeurNeuve * taux");

        assertThat(only(compile(json)).pointer()).isEqualTo("/pricing/coverages/3/steps/1/expression");
    }

    @Test
    void une_garantie_sans_composant_tarifaire_est_signalee() {
        ObjectNode json = autoParticulierWithPricing();
        ((ArrayNode) json.get("pricing").get("coverages")).remove(3);

        Finding finding = only(compile(json));

        assertThat(finding.pointer()).isEqualTo("/coverages/3");
        assertThat(finding.message().in("fr")).contains("VOL");
    }

    @Test
    void un_plancher_avant_toute_prime_est_signale() {
        ObjectNode json = autoParticulierWithPricing();
        ArrayNode steps = (ArrayNode) json.get("pricing").get("coverages").get(1).get("steps");
        steps.insert(0, Fixtures.JSON.createObjectNode().put("type", "FLOOR").put("minimum", "1000"));

        Finding finding = only(compile(json));

        assertThat(finding.pointer()).isEqualTo("/pricing/coverages/1/steps/0");
        assertThat(finding.message().in("en")).contains("premium");
    }

    @Test
    void une_cellule_illisible_ou_hors_liste_et_une_table_inconnue_sont_signalees() {
        ObjectNode json = autoParticulierWithPricing();
        ((ArrayNode) rows(json, 0).get(0).get("when")).set(0, "[1..");
        ((ArrayNode) rows(json, 0).get(1).get("when")).set(1, "GPL");
        pricingStep(json, 3, 0).put("table", "TAUX_INCONNU");

        assertThat(compile(json).findings())
                .extracting(Finding::pointer)
                .containsExactlyInAnyOrder(
                        "/pricing/tables/0/rows/0/when/0",
                        "/pricing/tables/0/rows/1/when/1",
                        "/pricing/coverages/3/steps/0/table");
        assertThat(compile(json).executable()).isFalse();
    }

    @Test
    void sans_modele_tarifaire_un_seul_constat_est_rendu() {
        ObjectNode json = autoParticulierWithPricing();
        json.remove("pricing");

        Finding finding = only(compile(json));

        assertThat(finding.pointer()).isEqualTo("/pricing");
        assertThat(finding.message().in("en")).contains("pricing model");
    }

    @Test
    void le_plancher_du_pack_compile_la_table_rc_minimum_de_la_branche() {
        CompiledPricing compiled = compile(withPackFloor(autoParticulierWithPricing()), "AUTOMOBILE", TestPacks.guinea());

        assertThat(compiled.findings()).isEmpty();
        CompiledStep floor = compiled.steps().get("RC").get(3);
        assertThat(floor).isInstanceOf(CompiledStep.PackFloor.class);
        CompiledTable table = ((CompiledStep.PackFloor) floor).table();
        assertThat(table.code()).isEqualTo("RC_MIN_AUTO");
        assertThat(table.lookup(vehicle(7, "ESSENCE")).result()).isEqualTo(60000.0);
        assertThat(table.lookup(vehicle(15, "ESSENCE")).result()).isEqualTo(90000.0);
    }

    @Test
    void un_plancher_a_soit_un_minimum_soit_la_source_du_pack() {
        ObjectNode both = autoParticulierWithPricing();
        pricingStep(both, 0, 3).put("source", "JURISDICTION_PACK");
        ObjectNode neither = autoParticulierWithPricing();
        pricingStep(neither, 0, 3).remove("minimum");

        for (ObjectNode json : List.of(both, neither)) {
            Finding finding = only(compile(json, "AUTOMOBILE", TestPacks.guinea()));
            assertThat(finding.pointer()).isEqualTo("/pricing/coverages/0/steps/3");
            assertThat(finding.message().in("fr")).isEqualTo("Un plancher a soit un minimum, soit la source JURISDICTION_PACK.");
            assertThat(finding.message().in("en")).isEqualTo("A floor has either a minimum or the JURISDICTION_PACK source.");
        }
    }

    @Test
    void sans_pack_en_vigueur_le_plancher_du_pack_est_signale_a_sa_source() {
        Finding finding = only(compile(withPackFloor(autoParticulierWithPricing()), "AUTOMOBILE", null));

        assertThat(finding.pointer()).isEqualTo("/pricing/coverages/0/steps/3/source");
        assertThat(finding.message().in("fr")).isEqualTo(
                "Aucun pack juridictionnel GN en vigueur au 2026-12-19 : le tarif minimum RC ne peut pas être appliqué.");
        assertThat(finding.message().in("en")).isEqualTo(
                "No GN jurisdiction pack in force on 2026-12-19: the compulsory liability minimum cannot be applied.");
    }

    @Test
    void un_pack_sans_tarif_minimum_pour_la_branche_est_signale() {
        Finding finding = only(compile(withPackFloor(autoParticulierWithPricing()), "HABITATION", TestPacks.guinea()));

        assertThat(finding.pointer()).isEqualTo("/pricing/coverages/0/steps/3");
        assertThat(finding.message().in("fr")).isEqualTo(
                "Le pack GN 2000.1 ne fixe pas de tarif minimum RC pour la branche HABITATION.");
        assertThat(finding.message().in("en")).isEqualTo(
                "The GN 2000.1 pack sets no compulsory liability minimum for the HABITATION line.");
    }

    @Test
    void une_entree_de_la_table_du_pack_absente_du_produit_est_signalee() {
        Finding finding = only(compile(withPackFloor(autoParticulierWithPricing()), "DEUX_TROIS_ROUES", TestPacks.guinea()));

        assertThat(finding.pointer()).isEqualTo("/pricing/coverages/0/steps/3");
        assertThat(finding.message().in("fr")).isEqualTo(
                "La table RC_MIN_2R du pack lit la variable cylindree : déclarez-la dans le modèle tarifaire.");
        assertThat(finding.message().in("en")).isEqualTo(
                "Pack table RC_MIN_2R reads the cylindree variable: declare it in the pricing model.");
    }

    @Test
    void une_cellule_du_pack_incompatible_avec_la_variable_du_produit_est_signalee() {
        ObjectNode json = withPackFloor(autoParticulierWithPricing());
        ObjectNode power = (ObjectNode) json.get("pricing").get("variables").get(0);
        power.put("type", "TEXT");
        power.remove("minimum");
        power.remove("maximum");

        CompiledPricing compiled = compile(json, "AUTOMOBILE", TestPacks.guinea());

        assertThat(messages(compiled, "/pricing/coverages/0/steps/3", "fr")).containsExactly(
                "Table RC_MIN_AUTO du pack, ligne 1 : Comparaison ou intervalle réservé aux variables numériques ;"
                        + " écrivez une valeur ou une liste.",
                "Table RC_MIN_AUTO du pack, ligne 2 : Comparaison ou intervalle réservé aux variables numériques ;"
                        + " écrivez une valeur ou une liste.");
        assertThat(messages(compiled, "/pricing/coverages/0/steps/3", "en")).first().isEqualTo(
                "Pack table RC_MIN_AUTO, row 1: Comparisons and intervals are for numeric variables only; write a"
                        + " value or a list.");
    }
}
