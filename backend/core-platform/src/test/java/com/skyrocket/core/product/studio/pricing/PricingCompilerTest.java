package com.skyrocket.core.product.studio.pricing;

import static com.skyrocket.core.product.studio.Fixtures.autoParticulierWithPricing;
import static com.skyrocket.core.product.studio.Fixtures.pricingStep;
import static com.skyrocket.core.product.studio.Fixtures.pricingTable;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;

import com.skyrocket.core.product.studio.Fixtures;
import com.skyrocket.core.product.studio.checks.Finding;
import com.skyrocket.core.product.studio.definition.DefinitionReader;
import java.util.Map;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

class PricingCompilerTest {

    static CompiledPricing compile(ObjectNode json) {
        return PricingCompiler.compile(DefinitionReader.read(json));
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
}
