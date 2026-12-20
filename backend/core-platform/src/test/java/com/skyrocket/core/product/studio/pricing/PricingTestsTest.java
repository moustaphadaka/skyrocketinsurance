package com.skyrocket.core.product.studio.pricing;

import static com.skyrocket.core.product.studio.Fixtures.autoParticulierWithPricing;
import static com.skyrocket.core.product.studio.Fixtures.autoParticulierWithTerm;
import static org.assertj.core.api.Assertions.assertThat;

import com.skyrocket.core.product.studio.checks.Finding;
import com.skyrocket.core.product.studio.definition.DefinitionReader;
import com.skyrocket.core.product.studio.definition.ProductDefinition;
import com.skyrocket.core.referential.JurisdictionPack;
import com.skyrocket.core.referential.TestPacks;
import com.skyrocket.kernel.money.CurrencyCode;
import java.time.LocalDate;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

class PricingTestsTest {

    static TestReport run(ObjectNode json) {
        return run(json, TestPacks.guinea());
    }

    static TestReport run(ObjectNode json, JurisdictionPack pack) {
        ProductDefinition definition = DefinitionReader.read(json);
        PricingContext context =
                new PricingContext(CurrencyCode.GNF, "AUTOMOBILE", "GN", LocalDate.parse("2026-12-19"), pack);
        return PricingTests.run(PricingCompiler.compile(definition, context), definition, context);
    }

    static ArrayNode tests(ObjectNode json) {
        return (ArrayNode) json.get("pricing").get("tests");
    }

    static ObjectNode expected(ObjectNode json, int test) {
        return (ObjectNode) tests(json).get(test).get("expected");
    }

    @Test
    void des_tests_justes_et_couvrants_passent_tous() {
        TestReport report = run(autoParticulierWithPricing());

        assertThat(report.runnable()).isTrue();
        assertThat(report.outcomes()).extracting(TestOutcome::code)
                .containsExactly("TIERS_CONAKRY", "TIERS_PLUS_VOL", "TOUS_RISQUES");
        assertThat(report.outcomes()).allSatisfy(outcome -> assertThat(outcome.passed()).isTrue());
        assertThat(report.outcomes().getFirst().actualTotal()).isEqualByComparingTo("135000");
        assertThat(report.uncovered()).isEmpty();
        assertThat(report.passed()).isTrue();
    }

    @Test
    void un_ecart_au_dela_de_la_tolerance_fait_echouer_le_test() {
        ObjectNode json = autoParticulierWithPricing();
        ((ObjectNode) expected(json, 0).get("coverages")).put("RC", "120001");
        expected(json, 0).put("total", "135001");

        TestOutcome outcome = run(json).outcomes().getFirst();

        assertThat(outcome.passed()).isFalse();
        assertThat(outcome.findings()).extracting(Finding::pointer).contains("/pricing/tests/0");
        assertThat(outcome.findings().getFirst().message().in("fr")).contains("RC").contains("120001").contains("120000");
        assertThat(outcome.findings().getFirst().message().in("en")).contains("expected");

        ((ObjectNode) tests(json).get(0)).put("tolerance", "1");
        assertThat(run(json).outcomes().getFirst().passed()).isTrue();
    }

    @Test
    void une_ligne_jamais_atteinte_est_signalee() {
        ObjectNode json = autoParticulierWithPricing();
        tests(json).remove(2);

        TestReport report = run(json);

        assertThat(report.uncovered()).extracting(Finding::pointer).contains("/pricing/tables/0/rows/2");
        assertThat(report.passed()).isFalse();
    }

    @Test
    void un_facteur_jamais_applique_est_signale() {
        ObjectNode json = autoParticulierWithPricing();
        tests(json).remove(2);
        tests(json).remove(0);

        assertThat(run(json).uncovered()).extracting(Finding::pointer)
                .contains("/pricing/coverages/0/steps/2/factors/0");
    }

    @Test
    void un_test_sur_une_formule_inconnue_echoue_avec_un_constat() {
        ObjectNode json = autoParticulierWithPricing();
        ((ObjectNode) tests(json).get(0)).put("plan", "INCONNUE");

        TestOutcome outcome = run(json).outcomes().getFirst();

        assertThat(outcome.passed()).isFalse();
        assertThat(outcome.findings()).extracting(Finding::pointer).containsExactly("/pricing/tests/0/plan");
    }

    @Test
    void une_prime_attendue_manquante_fait_echouer_le_test() {
        ObjectNode json = autoParticulierWithPricing();
        ((ObjectNode) expected(json, 0).get("coverages")).remove("DEFENSE_RECOURS");

        TestOutcome outcome = run(json).outcomes().getFirst();

        assertThat(outcome.passed()).isFalse();
        assertThat(outcome.findings().getFirst().message().in("fr")).contains("DEFENSE_RECOURS");
    }

    @Test
    void un_modele_non_executable_ne_joue_aucun_test() {
        ObjectNode json = autoParticulierWithPricing();
        json.remove("pricing");

        TestReport report = run(json);

        assertThat(report.runnable()).isFalse();
        assertThat(report.passed()).isFalse();
    }

    @Test
    void la_prime_ttc_attendue_est_comparee_a_la_quittance() {
        ObjectNode json = autoParticulierWithPricing();
        expected(json, 0).put("invoiceTotal", "157000");

        TestOutcome passed = run(json, TestPacks.guinea()).outcomes().getFirst();

        assertThat(passed.passed()).isTrue();
        assertThat(passed.actualInvoiceTotal()).isEqualByComparingTo("157000");

        expected(json, 0).put("invoiceTotal", "157100");
        TestOutcome failed = run(json, TestPacks.guinea()).outcomes().getFirst();

        assertThat(failed.passed()).isFalse();
        assertThat(failed.findings()).singleElement().satisfies(finding -> {
            assertThat(finding.pointer()).isEqualTo("/pricing/tests/0");
            assertThat(finding.message().in("fr")).contains("TTC").contains("157100").contains("157000");
        });
    }

    @Test
    void une_prime_ttc_attendue_sans_pack_en_vigueur_est_signalee() {
        ObjectNode json = autoParticulierWithPricing();
        ((ArrayNode) json.get("pricing").get("coverages").get(0).get("steps")).remove(4);

        TestOutcome outcome = run(json, null).outcomes().getFirst();

        assertThat(outcome.passed()).isFalse();
        assertThat(outcome.actualInvoiceTotal()).isNull();
        assertThat(outcome.findings()).singleElement().satisfies(finding -> {
            assertThat(finding.pointer()).isEqualTo("/pricing/tests/0/expected/invoiceTotal");
            assertThat(finding.message().in("fr")).isEqualTo(
                    "Test TIERS_CONAKRY : prime TTC attendue, mais aucun pack juridictionnel GN n'est en vigueur au"
                            + " 2026-12-19.");
            assertThat(finding.message().in("en")).isEqualTo(
                    "Test TIERS_CONAKRY: an all-taxes premium is expected, but no GN jurisdiction pack is in force on"
                            + " 2026-12-19.");
        });
    }

    @Test
    void les_lignes_de_la_table_du_pack_ne_comptent_pas_dans_la_couverture() {
        TestReport report = run(autoParticulierWithPricing(), TestPacks.guinea());

        assertThat(report.outcomes()).allSatisfy(outcome -> assertThat(outcome.passed()).isTrue());
        assertThat(report.uncovered()).isEmpty();
    }

    @Test
    void les_lignes_de_la_table_de_court_terme_comptent_dans_la_couverture() {
        TestReport complete = run(autoParticulierWithTerm());
        ObjectNode json = autoParticulierWithTerm();
        tests(json).remove(3);

        assertThat(complete.outcomes()).allSatisfy(outcome -> assertThat(outcome.passed()).isTrue());
        assertThat(complete.uncovered()).isEmpty();
        assertThat(run(json).uncovered()).extracting(Finding::pointer).containsExactly("/pricing/tables/2/rows/0");
    }
}
