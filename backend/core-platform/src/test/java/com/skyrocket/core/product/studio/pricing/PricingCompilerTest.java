package com.skyrocket.core.product.studio.pricing;

import static com.skyrocket.core.product.studio.Fixtures.autoParticulierWithPricing;
import static com.skyrocket.core.product.studio.Fixtures.autoParticulierWithTerm;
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
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

class PricingCompilerTest {

    static CompiledPricing compile(ObjectNode json) {
        return compile(json, "AUTOMOBILE", TestPacks.guinea());
    }

    static CompiledPricing compile(ObjectNode json, String lineOfBusiness, JurisdictionPack pack) {
        return PricingCompiler.compile(DefinitionReader.read(json), context(lineOfBusiness, pack));
    }

    static PricingContext context(String lineOfBusiness, JurisdictionPack pack) {
        return new PricingContext(CurrencyCode.GNF, lineOfBusiness, "GN", LocalDate.parse("2026-12-19"), pack);
    }

    /** Pointeur du plancher du pack, dernière étape de la RC dans la fixture. */
    static final String PACK_FLOOR = "/pricing/coverages/0/steps/4";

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
    void le_modele_et_ses_regles_compilent_sans_constat() {
        CompiledPricing compiled = compile(Fixtures.withRules(autoParticulierWithPricing()));

        assertThat(compiled.findings()).isEmpty();
        assertThat(compiled.rules()).extracting(rule -> rule.rule().code())
                .containsExactly("VALEUR_ELEVEE", "PUISSANCE_HORS_CIBLE", "SANS_ANTIVOL");
    }

    @Test
    void une_regle_mal_ecrite_est_signalee_sous_son_pointeur() {
        ObjectNode json = Fixtures.withRules(autoParticulierWithPricing());
        ArrayNode rules = (ArrayNode) json.get("pricing").get("rules");
        ((ObjectNode) rules.get(1)).put("code", "VALEUR_ELEVEE");
        ((ObjectNode) rules.get(2)).put("condition", "antivol &&");
        Fixtures.rule(rules, "DOUBLE_VALEUR", "WARNING", "valeurVenale * 2.0", "Message.", "Message.");
        Fixtures.rule(rules, "RENVOI_SANS_NIVEAU", "REFERRAL", "antivol", "Message.", "Message.");
        Fixtures.rule(rules, "NIVEAU_TROP_HAUT", "REFERRAL", "antivol", "Message.", "Message.").put("level", 4);
        Fixtures.rule(rules, "AVERTISSEMENT_NIVELE", "WARNING", "antivol", "Message.", "Message.").put("level", 1);
        Fixtures.rule(rules, "FORMULE", "WARNING", "plan == 'TIERS_PLUS'", "Message.", "Message.");

        CompiledPricing compiled = compile(json);

        assertThat(messages(compiled, "/pricing/rules/1/code", "fr")).singleElement().asString()
                .contains("VALEUR_ELEVEE");
        assertThat(messages(compiled, "/pricing/rules/2/condition", "fr")).singleElement().asString()
                .startsWith("Expression invalide");
        assertThat(messages(compiled, "/pricing/rules/3/condition", "fr")).singleElement().asString().contains("bool");
        assertThat(messages(compiled, "/pricing/rules/4/level", "fr")).singleElement().asString().contains("1 à 3");
        assertThat(messages(compiled, "/pricing/rules/5/level", "fr")).singleElement().asString().contains("1 à 3");
        assertThat(messages(compiled, "/pricing/rules/6/level", "fr")).singleElement().asString().contains("renvoi");
        assertThat(messages(compiled, "/pricing/rules/7/condition", "fr")).isEmpty();
        assertThat(compiled.findings()).hasSize(6);
        assertThat(compiled.executable()).isFalse();
    }

    @Test
    void le_modele_auto_particulier_compile_sans_constat() {
        CompiledPricing compiled = compile(autoParticulierWithPricing());

        assertThat(compiled.findings()).isEmpty();
        assertThat(compiled.executable()).isTrue();
        assertThat(compiled.tables()).containsOnlyKeys("RC_BASE", "TAUX_VOL");
        assertThat(compiled.steps()).containsOnlyKeys("RC", "DEFENSE_RECOURS", "BRIS_GLACES", "VOL", "DOMMAGES");
        assertThat(compiled.steps().get("RC")).hasSize(5);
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
        CompiledPricing compiled = compile(autoParticulierWithPricing(), "AUTOMOBILE", TestPacks.guinea());

        assertThat(compiled.findings()).isEmpty();
        CompiledStep floor = compiled.steps().get("RC").get(4);
        assertThat(floor).isInstanceOf(CompiledStep.PackFloor.class);
        CompiledTable table = ((CompiledStep.PackFloor) floor).table();
        assertThat(table.code()).isEqualTo("RC_MIN_AUTO");
        assertThat(table.lookup(vehicle(7, "ESSENCE")).result()).isEqualTo(60000.0);
        assertThat(table.lookup(vehicle(15, "ESSENCE")).result()).isEqualTo(90000.0);
    }

    @Test
    void un_plancher_a_soit_un_minimum_soit_la_source_du_pack() {
        ObjectNode both = autoParticulierWithPricing();
        pricingStep(both, 0, 4).put("minimum", "1000");
        ObjectNode neither = autoParticulierWithPricing();
        pricingStep(neither, 0, 4).remove("source");

        for (ObjectNode json : List.of(both, neither)) {
            Finding finding = only(compile(json, "AUTOMOBILE", TestPacks.guinea()));
            assertThat(finding.pointer()).isEqualTo(PACK_FLOOR);
            assertThat(finding.message().in("fr")).isEqualTo("Un plancher a soit un minimum, soit la source JURISDICTION_PACK.");
            assertThat(finding.message().in("en")).isEqualTo("A floor has either a minimum or the JURISDICTION_PACK source.");
        }
    }

    @Test
    void sans_pack_en_vigueur_le_plancher_du_pack_est_signale_a_sa_source() {
        Finding finding = only(compile(autoParticulierWithPricing(), "AUTOMOBILE", null));

        assertThat(finding.pointer()).isEqualTo(PACK_FLOOR + "/source");
        assertThat(finding.message().in("fr")).isEqualTo(
                "Aucun pack juridictionnel GN en vigueur au 2026-12-19 : le tarif minimum RC ne peut pas être appliqué.");
        assertThat(finding.message().in("en")).isEqualTo(
                "No GN jurisdiction pack in force on 2026-12-19: the compulsory liability minimum cannot be applied.");
    }

    @Test
    void un_pack_sans_tarif_minimum_pour_la_branche_est_signale() {
        Finding finding = only(compile(autoParticulierWithPricing(), "HABITATION", TestPacks.guinea()));

        assertThat(finding.pointer()).isEqualTo(PACK_FLOOR);
        assertThat(finding.message().in("fr")).isEqualTo(
                "Le pack GN 2000.1 ne fixe pas de tarif minimum RC pour la branche HABITATION.");
        assertThat(finding.message().in("en")).isEqualTo(
                "The GN 2000.1 pack sets no compulsory liability minimum for the HABITATION line.");
    }

    @Test
    void une_entree_de_la_table_du_pack_absente_du_produit_est_signalee() {
        Finding finding = only(compile(autoParticulierWithPricing(), "DEUX_TROIS_ROUES", TestPacks.guinea()));

        assertThat(finding.pointer()).isEqualTo(PACK_FLOOR);
        assertThat(finding.message().in("fr")).isEqualTo(
                "La table RC_MIN_2R du pack lit la variable cylindree : déclarez-la dans le modèle tarifaire.");
        assertThat(finding.message().in("en")).isEqualTo(
                "Pack table RC_MIN_2R reads the cylindree variable: declare it in the pricing model.");
    }

    @Test
    void une_cellule_du_pack_incompatible_avec_la_variable_du_produit_est_signalee() {
        ObjectNode json = autoParticulierWithPricing();
        ObjectNode power = (ObjectNode) json.get("pricing").get("variables").get(0);
        power.put("type", "TEXT");
        power.remove("minimum");
        power.remove("maximum");

        CompiledPricing compiled = compile(json, "AUTOMOBILE", TestPacks.guinea());

        assertThat(messages(compiled, PACK_FLOOR, "fr")).containsExactly(
                "Table RC_MIN_AUTO du pack, ligne 1 : Comparaison ou intervalle réservé aux variables numériques ;"
                        + " écrivez une valeur ou une liste.",
                "Table RC_MIN_AUTO du pack, ligne 2 : Comparaison ou intervalle réservé aux variables numériques ;"
                        + " écrivez une valeur ou une liste.");
        assertThat(messages(compiled, PACK_FLOOR, "en")).first().isEqualTo(
                "Pack table RC_MIN_AUTO, row 1: Comparisons and intervals are for numeric variables only; write a"
                        + " value or a list.");
    }

    // Durée, ajustements et fractionnement (fixture autoParticulierWithTerm : RC = TABLE, FORMULA,
    // COEFFICIENTS, ADJUSTMENT, FLOOR, FLOOR du pack, DURATION ; défense-recours = FORMULA, DURATION).

    static ArrayNode rcSteps(ObjectNode json) {
        return (ArrayNode) json.get("pricing").get("coverages").get(0).get("steps");
    }

    static ObjectNode variable(ObjectNode json, String code) {
        for (var node : json.get("pricing").get("variables")) {
            if (node.get("code").asString().equals(code)) {
                return (ObjectNode) node;
            }
        }
        throw new IllegalArgumentException(code);
    }

    static List<String> pointers(CompiledPricing compiled) {
        return compiled.findings().stream().map(Finding::pointer).toList();
    }

    @Test
    void le_modele_avec_duree_et_fractionnement_compile_sans_constat() {
        CompiledPricing compiled = compile(autoParticulierWithTerm());

        assertThat(compiled.findings()).isEmpty();
        assertThat(compiled.termVariable()).isEqualTo("dureeMois");
        assertThat(compiled.instalments().options()).hasSize(4);
        assertThat(compiled.steps().get("RC")).hasSize(7);
        assertThat(compiled.steps().get("RC").get(3)).isEqualTo(
                new CompiledStep.Adjustment(3, "/pricing/coverages/0/steps/3", "remise"));
        assertThat(compiled.steps().get("RC").get(6)).isInstanceOfSatisfying(CompiledStep.Duration.class,
                duration -> assertThat(duration.table().code()).isEqualTo("COURT_TERME"));
        assertThat(compiled.steps().get("DEFENSE_RECOURS").get(1)).isInstanceOfSatisfying(CompiledStep.Duration.class,
                duration -> assertThat(duration.table()).isNull());
    }

    @Test
    void la_variable_d_un_ajustement_doit_etre_une_variable_numerique() {
        ObjectNode missing = autoParticulierWithTerm();
        ((ObjectNode) rcSteps(missing).get(3)).remove("variable");
        ObjectNode unknown = autoParticulierWithTerm();
        ((ObjectNode) rcSteps(unknown).get(3)).put("variable", "rabais");
        ObjectNode text = autoParticulierWithTerm();
        ((ObjectNode) rcSteps(text).get(3)).put("variable", "zone");

        for (ObjectNode json : List.of(missing, unknown, text)) {
            assertThat(pointers(compile(json))).containsExactly("/pricing/coverages/0/steps/3/variable");
        }
        assertThat(only(compile(unknown)).message().in("fr")).contains("rabais");
        assertThat(only(compile(text)).message().in("en")).contains("number");
    }

    @Test
    void un_ajustement_doit_etre_borne_et_ne_peut_pas_annuler_la_prime() {
        ObjectNode unbounded = autoParticulierWithTerm();
        variable(unbounded, "remise").remove("minimum");
        ObjectNode belowHundred = autoParticulierWithTerm();
        variable(belowHundred, "remise").put("minimum", "-150");

        assertThat(pointers(compile(unbounded))).containsExactly("/pricing/coverages/0/steps/3/variable");
        assertThat(only(compile(unbounded)).message().in("fr")).contains("minimum et un maximum");
        assertThat(pointers(compile(belowHundred))).containsExactly("/pricing/coverages/0/steps/3/variable");
        assertThat(only(compile(belowHundred)).message().in("en")).contains("-100");
    }

    @Test
    void un_ajustement_apres_un_plancher_est_signale() {
        ObjectNode json = autoParticulierWithTerm();
        ArrayNode steps = rcSteps(json);
        steps.insert(5, steps.remove(3));

        CompiledPricing compiled = compile(json);

        assertThat(pointers(compiled)).containsExactly("/pricing/coverages/0/steps/5");
        assertThat(only(compiled).message().in("fr")).contains("avant les planchers");
    }

    @Test
    void une_duree_sans_reglage_de_duree_est_signalee() {
        ObjectNode json = autoParticulierWithTerm();
        ((ObjectNode) json.get("pricing")).remove("term");

        assertThat(pointers(compile(json)))
                .containsExactlyInAnyOrder("/pricing/coverages/0/steps/6", "/pricing/coverages/1/steps/1");
        assertThat(messages(compile(json), "/pricing/coverages/0/steps/6", "fr").getFirst()).contains("pricing.term");
    }

    @Test
    void une_duree_avant_un_plancher_ou_en_double_est_signalee() {
        ObjectNode early = autoParticulierWithTerm();
        ArrayNode steps = rcSteps(early);
        steps.insert(4, steps.remove(6));
        ObjectNode twice = autoParticulierWithTerm();
        rcSteps(twice).addObject().put("type", "DURATION");

        assertThat(pointers(compile(early))).containsExactly("/pricing/coverages/0/steps/4");
        assertThat(only(compile(early)).message().in("fr")).contains("après les planchers");
        assertThat(pointers(compile(twice))).containsExactly("/pricing/coverages/0/steps/7");
        assertThat(only(compile(twice)).message().in("en")).contains("once");
    }

    @Test
    void la_table_d_une_duree_doit_exister() {
        ObjectNode json = autoParticulierWithTerm();
        ((ObjectNode) rcSteps(json).get(6)).put("table", "INCONNUE");

        assertThat(pointers(compile(json))).containsExactly("/pricing/coverages/0/steps/6/table");
    }

    @Test
    void ajustement_et_duree_exigent_une_prime_deja_calculee() {
        ObjectNode json = autoParticulierWithTerm();
        ArrayNode defense = (ArrayNode) json.get("pricing").get("coverages").get(1).get("steps");
        defense.insert(0, defense.remove(1));
        ArrayNode rc = rcSteps(json);
        rc.insert(0, rc.remove(3));

        assertThat(pointers(compile(json)))
                .containsExactlyInAnyOrder("/pricing/coverages/0/steps/0", "/pricing/coverages/1/steps/0");
    }

    @Test
    void la_variable_de_duree_est_un_nombre_de_mois_entre_1_et_12() {
        ObjectNode unknown = autoParticulierWithTerm();
        ((ObjectNode) unknown.get("pricing").get("term")).put("variable", "duree");
        ObjectNode text = autoParticulierWithTerm();
        ((ObjectNode) text.get("pricing").get("term")).put("variable", "energie");
        ObjectNode tooLong = autoParticulierWithTerm();
        variable(tooLong, "dureeMois").put("maximum", "24");
        ObjectNode unbounded = autoParticulierWithTerm();
        variable(unbounded, "dureeMois").remove("minimum");

        for (ObjectNode json : List.of(unknown, text, tooLong, unbounded)) {
            assertThat(pointers(compile(json))).containsExactly("/pricing/term/variable");
        }
        assertThat(only(compile(tooLong)).message().in("fr")).contains("entre 1 et 12");
    }

    @Test
    void la_variable_de_fractionnement_est_une_variable_textuelle() {
        ObjectNode unknown = autoParticulierWithTerm();
        ((ObjectNode) unknown.get("pricing").get("instalments")).put("variable", "paiement");
        ObjectNode number = autoParticulierWithTerm();
        ((ObjectNode) number.get("pricing").get("instalments")).put("variable", "puissanceFiscale");

        for (ObjectNode json : List.of(unknown, number)) {
            assertThat(pointers(compile(json))).containsExactly("/pricing/instalments/variable");
        }
    }

    @Test
    void une_option_de_fractionnement_en_double_ou_hors_des_valeurs_est_signalee() {
        ObjectNode json = autoParticulierWithTerm();
        ArrayNode options = (ArrayNode) json.get("pricing").get("instalments").get("options");
        ((ObjectNode) options.get(1)).put("value", "ANNUEL");
        ((ObjectNode) options.get(3)).put("value", "HEBDOMADAIRE");

        CompiledPricing compiled = compile(json);

        assertThat(pointers(compiled)).containsExactly(
                "/pricing/instalments/options/1/value",
                "/pricing/instalments/options/3/value",
                "/pricing/instalments/options");
        assertThat(messages(compiled, "/pricing/instalments/options/3/value", "fr").getFirst())
                .contains("HEBDOMADAIRE");
    }

    @Test
    void chaque_valeur_de_la_variable_de_fractionnement_a_son_option() {
        ObjectNode json = autoParticulierWithTerm();
        ((ArrayNode) json.get("pricing").get("instalments").get("options")).remove(3);

        CompiledPricing compiled = compile(json);

        assertThat(pointers(compiled)).containsExactly("/pricing/instalments/options");
        assertThat(messages(compiled, "/pricing/instalments/options", "fr").getFirst()).contains("MENSUEL");
        assertThat(messages(compiled, "/pricing/instalments/options", "en").getFirst()).contains("MENSUEL");
    }

    @Test
    void la_variable_de_fractionnement_propose_une_liste_de_valeurs() {
        ObjectNode json = autoParticulierWithTerm();
        for (JsonNode variable : json.get("pricing").get("variables")) {
            if (variable.get("code").asString().equals("fractionnement")) {
                ((ObjectNode) variable).remove("values");
            }
        }

        CompiledPricing compiled = compile(json);

        assertThat(pointers(compiled)).containsExactly("/pricing/instalments/variable");
        assertThat(messages(compiled, "/pricing/instalments/variable", "fr").getFirst()).contains("liste de valeurs");
    }
}
