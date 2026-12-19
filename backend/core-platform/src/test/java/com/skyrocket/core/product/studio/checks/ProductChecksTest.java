package com.skyrocket.core.product.studio.checks;

import static com.skyrocket.core.product.studio.Fixtures.autoParticulier;
import static com.skyrocket.core.product.studio.Fixtures.autoParticulierWithPricing;
import static com.skyrocket.core.product.studio.Fixtures.coverage;
import static com.skyrocket.core.product.studio.Fixtures.plan;
import static com.skyrocket.core.product.studio.Fixtures.planCoverages;
import static org.assertj.core.api.Assertions.assertThat;

import com.skyrocket.core.product.studio.definition.DefinitionReader;
import com.skyrocket.core.product.studio.definition.ProductDefinition;
import com.skyrocket.core.product.studio.pricing.CompiledPricing;
import com.skyrocket.core.product.studio.pricing.PricingCompiler;
import com.skyrocket.core.product.studio.pricing.PricingContext;
import com.skyrocket.core.product.studio.pricing.PricingTests;
import com.skyrocket.kernel.money.CurrencyCode;
import java.util.List;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

class ProductChecksTest {

    static final ProductHeader AUTO = new ProductHeader("AUTO-PART-GN", "AUTOMOBILE", "GN", CurrencyCode.GNF);
    static final ProductHeader HOME = new ProductHeader("MRH-GN", "HABITATION", "GN", CurrencyCode.GNF);

    static List<CheckResult> run(ProductHeader header, ObjectNode json) {
        ProductDefinition definition = DefinitionReader.read(json);
        CompiledPricing compiled = PricingCompiler.compile(definition, new PricingContext(CurrencyCode.GNF, "AUTOMOBILE", "GN", null, null));
        return ProductChecks.run(
                header,
                definition,
                compiled.findings(),
                PricingTests.run(compiled, definition, new PricingContext(header.currency(), "AUTOMOBILE", "GN", null, null)).findings());
    }

    static CheckResult result(List<CheckResult> results, String code) {
        return results.stream().filter(r -> r.code().equals(code)).findFirst().orElseThrow();
    }

    static void removeCoverageFromPlan(ObjectNode json, int planIndex, String coverageCode) {
        var coverages = planCoverages(json, planIndex);
        for (int i = 0; i < coverages.size(); i++) {
            if (coverages.get(i).get("coverageCode").asString().equals(coverageCode)) {
                coverages.remove(i);
                return;
            }
        }
    }

    @Test
    void la_definition_complete_avec_modele_et_tests_justes_satisfait_les_sept_controles_dans_l_ordre() {
        List<CheckResult> results = run(AUTO, autoParticulierWithPricing());

        assertThat(results)
                .extracting(CheckResult::code)
                .containsExactly("STRUCTURE", "COVERAGE_ATTRIBUTES", "MOTOR_LIABILITY", "AMOUNTS", "TRANSLATIONS",
                        "PRICING", "TESTS");
        assertThat(results).allSatisfy(r -> {
            assertThat(r.status()).as(r.code()).isEqualTo(CheckStatus.PASSED);
            assertThat(r.findings()).as(r.code()).isEmpty();
        });
        assertThat(ProductChecks.allPassed(results)).isTrue();
    }

    @Test
    void sans_modele_tarifaire_les_controles_pricing_et_tests_echouent() {
        List<CheckResult> results = run(AUTO, autoParticulier());

        CheckResult pricing = result(results, "PRICING");
        assertThat(pricing.status()).isEqualTo(CheckStatus.FAILED);
        assertThat(pricing.findings()).extracting(Finding::pointer).containsExactly("/pricing");
        CheckResult tests = result(results, "TESTS");
        assertThat(tests.status()).isEqualTo(CheckStatus.FAILED);
        assertThat(tests.findings()).extracting(Finding::pointer).containsExactly("/pricing");
        assertThat(tests.findings().getFirst().message().in("fr")).contains("corrigez d'abord le modèle tarifaire");
        assertThat(tests.findings().getFirst().message().in("en")).contains("fix the pricing model first");
        assertThat(ProductChecks.allPassed(results)).isFalse();
    }

    @Test
    void un_test_faux_fait_echouer_tests_avec_l_ecart_de_la_garantie() {
        ObjectNode json = autoParticulierWithPricing();
        ((ObjectNode) json.get("pricing").get("tests").get(0).get("expected").get("coverages")).put("RC", "125000");

        List<CheckResult> results = run(AUTO, json);

        assertThat(result(results, "PRICING").status()).isEqualTo(CheckStatus.PASSED);
        CheckResult tests = result(results, "TESTS");
        assertThat(tests.status()).isEqualTo(CheckStatus.FAILED);
        assertThat(tests.findings()).extracting(Finding::pointer).contains("/pricing/tests/0");
        Finding gap = tests.findings().getFirst();
        assertThat(gap.pointer()).isEqualTo("/pricing/tests/0");
        assertThat(gap.message().in("fr")).contains("TIERS_CONAKRY", "RC", "attendue 125000", "obtenue 120000");
        assertThat(gap.message().in("en")).contains("TIERS_CONAKRY", "RC", "expected 125000", "got 120000");
    }

    @Test
    void une_ligne_de_table_qu_aucun_test_n_atteint_fait_echouer_tests() {
        ObjectNode json = autoParticulierWithPricing();
        ((ArrayNode) json.get("pricing").get("tests")).remove(2);

        CheckResult tests = result(run(AUTO, json), "TESTS");

        assertThat(tests.status()).isEqualTo(CheckStatus.FAILED);
        assertThat(tests.findings())
                .extracting(Finding::pointer)
                .containsExactly("/pricing/tables/0/rows/2", "/pricing/tables/1/rows/1");
    }

    @Test
    void un_modele_sans_jeu_de_test_fait_echouer_tests() {
        ObjectNode json = autoParticulierWithPricing();
        ((ArrayNode) json.get("pricing").get("tests")).removeAll();

        CheckResult tests = result(run(AUTO, json), "TESTS");

        assertThat(tests.status()).isEqualTo(CheckStatus.FAILED);
        assertThat(tests.findings()).extracting(Finding::pointer).startsWith("/pricing/tests");
        assertThat(tests.findings().getFirst().message().in("fr")).contains("au moins un jeu de test");
    }

    @Test
    void une_formule_auto_sans_responsabilite_civile_est_refusee() {
        ObjectNode json = autoParticulier();
        removeCoverageFromPlan(json, 0, "RC");

        List<CheckResult> results = run(AUTO, json);
        CheckResult liability = result(results, "MOTOR_LIABILITY");

        assertThat(liability.status()).isEqualTo(CheckStatus.FAILED);
        assertThat(liability.findings()).extracting(Finding::pointer).containsExactly("/plans/0/coverages");
        assertThat(liability.findings().getFirst().message().in("fr")).contains("TIERS");
        assertThat(liability.findings().getFirst().message().in("en")).contains("TIERS");
        assertThat(ProductChecks.allPassed(results)).isFalse();
    }

    @Test
    void une_responsabilite_civile_seulement_optionnelle_ne_suffit_pas() {
        ObjectNode json = autoParticulier();
        ((ObjectNode) planCoverages(json, 0).get(0)).put("inclusion", "OPTIONAL");

        assertThat(result(run(AUTO, json), "MOTOR_LIABILITY").findings())
                .extracting(Finding::pointer)
                .containsExactly("/plans/0/coverages");
    }

    @Test
    void une_garantie_dans_aucune_formule_est_orpheline() {
        ObjectNode json = autoParticulier();
        removeCoverageFromPlan(json, 1, "VOL");
        removeCoverageFromPlan(json, 2, "VOL");

        CheckResult structure = result(run(AUTO, json), "STRUCTURE");

        assertThat(structure.status()).isEqualTo(CheckStatus.FAILED);
        assertThat(structure.findings()).extracting(Finding::pointer).containsExactly("/coverages/3");
    }

    @Test
    void une_formule_qui_reference_une_garantie_inexistante_ou_un_code_en_double_est_refusee() {
        ObjectNode json = autoParticulier();
        ((ObjectNode) planCoverages(json, 0).get(1)).put("coverageCode", "INCENDIE");
        coverage(json, 4).put("code", "VOL");

        assertThat(result(run(AUTO, json), "STRUCTURE").findings())
                .extracting(Finding::pointer)
                .contains("/plans/0/coverages/1/coverageCode", "/coverages/4/code");
    }

    @Test
    void une_definition_vide_n_a_ni_garantie_ni_formule() {
        ObjectNode json = autoParticulier();
        json.putArray("coverages");
        json.putArray("plans");

        assertThat(result(run(AUTO, json), "STRUCTURE").findings())
                .extracting(Finding::pointer)
                .containsExactly("/coverages", "/plans");
    }

    @Test
    void les_attributs_fiscaux_et_reglementaires_sont_requis() {
        ObjectNode json = autoParticulier();
        coverage(json, 1).remove("taxCategory");
        coverage(json, 2).put("regulatoryCode", " ");

        CheckResult attributes = result(run(AUTO, json), "COVERAGE_ATTRIBUTES");

        assertThat(attributes.status()).isEqualTo(CheckStatus.FAILED);
        assertThat(attributes.findings())
                .extracting(Finding::pointer)
                .containsExactly("/coverages/1/taxCategory", "/coverages/2/regulatoryCode");
    }

    @Test
    void un_nom_anglais_vide_est_une_traduction_manquante() {
        ObjectNode json = autoParticulier();
        ((ObjectNode) plan(json, 1).get("name")).put("en", "");

        CheckResult translations = result(run(AUTO, json), "TRANSLATIONS");

        assertThat(translations.status()).isEqualTo(CheckStatus.FAILED);
        assertThat(translations.findings()).extracting(Finding::pointer).containsExactly("/plans/1/name/en");
    }

    @Test
    void une_franchise_dans_une_autre_devise_que_celle_du_produit_est_refusee() {
        ObjectNode json = autoParticulier();
        ((ObjectNode) coverage(json, 2).get("deductibles").get(0).get("amount")).put("currency", "XOF");

        CheckResult amounts = result(run(AUTO, json), "AMOUNTS");

        assertThat(amounts.status()).isEqualTo(CheckStatus.FAILED);
        assertThat(amounts.findings())
                .extracting(Finding::pointer)
                .containsExactly("/coverages/2/deductibles/0/amount/currency");
    }

    @Test
    void un_montant_decimal_en_gnf_un_pourcentage_hors_bornes_et_un_type_incoherent_sont_refuses() {
        ObjectNode json = autoParticulier();
        ((ObjectNode) coverage(json, 2).get("deductibles").get(0).get("amount")).put("amount", "12.5");
        ((ObjectNode) coverage(json, 3).get("limits").get(0)).put("percentage", "120");
        ((ObjectNode) coverage(json, 1).get("limits").get(0)).remove("amount");

        assertThat(result(run(AUTO, json), "AMOUNTS").findings())
                .extracting(Finding::pointer)
                .containsExactly(
                        "/coverages/1/limits/0/amount",
                        "/coverages/2/deductibles/0/amount/amount",
                        "/coverages/3/limits/0/percentage");
    }

    @Test
    void la_responsabilite_civile_automobile_ne_concerne_pas_l_habitation() {
        ObjectNode json = autoParticulier();
        removeCoverageFromPlan(json, 0, "RC");
        removeCoverageFromPlan(json, 1, "RC");
        removeCoverageFromPlan(json, 2, "RC");

        CheckResult liability = result(run(HOME, json), "MOTOR_LIABILITY");

        assertThat(liability.status()).isEqualTo(CheckStatus.PASSED);
        assertThat(liability.findings()).isEmpty();
    }
}
