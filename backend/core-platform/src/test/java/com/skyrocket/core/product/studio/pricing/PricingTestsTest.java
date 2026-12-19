package com.skyrocket.core.product.studio.pricing;

import static com.skyrocket.core.product.studio.Fixtures.autoParticulierWithPricing;
import static org.assertj.core.api.Assertions.assertThat;

import com.skyrocket.core.product.studio.checks.Finding;
import com.skyrocket.core.product.studio.definition.DefinitionReader;
import com.skyrocket.core.product.studio.definition.ProductDefinition;
import com.skyrocket.kernel.money.CurrencyCode;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

class PricingTestsTest {

    static TestReport run(ObjectNode json) {
        ProductDefinition definition = DefinitionReader.read(json);
        return PricingTests.run(PricingCompiler.compile(definition, new PricingContext(CurrencyCode.GNF, "AUTOMOBILE", "GN", null, null)), definition, CurrencyCode.GNF);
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
}
