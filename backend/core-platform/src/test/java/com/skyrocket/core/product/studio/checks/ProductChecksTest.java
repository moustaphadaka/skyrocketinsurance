package com.skyrocket.core.product.studio.checks;

import static com.skyrocket.core.product.studio.Fixtures.autoParticulier;
import static com.skyrocket.core.product.studio.Fixtures.autoParticulierWithPricing;
import static com.skyrocket.core.product.studio.Fixtures.autoParticulierWithTerm;
import static com.skyrocket.core.product.studio.Fixtures.coverage;
import static com.skyrocket.core.product.studio.Fixtures.plan;
import static com.skyrocket.core.product.studio.Fixtures.planCoverages;
import static com.skyrocket.core.product.studio.Fixtures.question;
import static com.skyrocket.core.product.studio.Fixtures.withCommissions;
import static com.skyrocket.core.product.studio.Fixtures.withQuestionnaire;
import static org.assertj.core.api.Assertions.assertThat;

import com.skyrocket.core.product.studio.definition.DefinitionReader;
import com.skyrocket.core.product.studio.definition.ProductDefinition;
import com.skyrocket.core.product.studio.pricing.CompiledPricing;
import com.skyrocket.core.product.studio.pricing.PricingCompiler;
import com.skyrocket.core.product.studio.pricing.PricingContext;
import com.skyrocket.core.product.studio.pricing.PricingTests;
import com.skyrocket.core.referential.JurisdictionPack;
import com.skyrocket.core.referential.TestPacks;
import com.skyrocket.kernel.money.CurrencyCode;
import java.time.LocalDate;
import java.util.List;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

class ProductChecksTest {

    static final ProductHeader AUTO = new ProductHeader("AUTO-PART-GN", "AUTOMOBILE", "GN", CurrencyCode.GNF);
    static final ProductHeader HOME = new ProductHeader("MRH-GN", "HABITATION", "GN", CurrencyCode.GNF);

    static final LocalDate DATE = LocalDate.parse("2026-12-19");

    static List<CheckResult> run(ProductHeader header, ObjectNode json) {
        return run(header, json, TestPacks.guinea());
    }

    static List<CheckResult> run(ProductHeader header, ObjectNode json, JurisdictionPack pack) {
        ProductDefinition definition = DefinitionReader.read(json);
        PricingContext context = new PricingContext(
                header.currency(), header.lineOfBusiness(), header.jurisdiction(), DATE, pack);
        CompiledPricing compiled = PricingCompiler.compile(definition, context);
        return ProductChecks.run(
                header,
                definition,
                pack,
                DATE,
                compiled.findings(),
                PricingTests.run(compiled, definition, context).findings());
    }

    /** Pack de test modifié avant lecture. */
    static JurisdictionPack pack(java.util.function.Consumer<ObjectNode> change) {
        ObjectNode json = TestPacks.json("GN/2000.1.json");
        change.accept(json);
        return TestPacks.read(json);
    }

    static List<String> messages(CheckResult result, String language) {
        return result.findings().stream().map(finding -> finding.message().in(language)).toList();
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
    void les_onze_controles_dans_l_ordre() {
        List<CheckResult> results = run(AUTO, withCommissions(withQuestionnaire(autoParticulierWithPricing())));

        assertThat(results)
                .extracting(CheckResult::code)
                .containsExactly("STRUCTURE", "COVERAGE_ATTRIBUTES", "MOTOR_LIABILITY", "AMOUNTS", "TRANSLATIONS",
                        "REGULATORY_FLOOR", "TAXES_AND_FEES", "QUESTIONNAIRE", "COMMISSIONS", "PRICING", "TESTS");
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
    void les_libelles_du_questionnaire_sont_traduits() {
        ObjectNode json = withQuestionnaire(autoParticulierWithPricing());
        ((ObjectNode) json.get("questionnaire").get("steps").get(1).get("title")).remove("en");
        ((ObjectNode) question(json, 4).get("label")).remove("en");
        ((ObjectNode) question(json, 4).get("help")).put("en", " ");
        ((ObjectNode) question(json, 2).get("options").get(1).get("label")).remove("en");

        CheckResult translations = result(run(AUTO, json), "TRANSLATIONS");

        assertThat(translations.findings()).extracting(Finding::pointer).containsExactlyInAnyOrder(
                "/questionnaire/steps/1/title/en",
                "/questionnaire/questions/4/label/en",
                "/questionnaire/questions/4/help/en",
                "/questionnaire/questions/2/options/1/label/en");
        assertThat(messages(translations, "fr")).anySatisfy(message -> assertThat(message).contains("antivol"));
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

    @Test
    void sans_pack_en_vigueur_le_tarif_minimum_et_les_taxes_ne_se_verifient_pas() {
        List<CheckResult> results = run(AUTO, autoParticulierWithPricing(), null);

        CheckResult floor = result(results, "REGULATORY_FLOOR");
        assertThat(floor.status()).isEqualTo(CheckStatus.FAILED);
        assertThat(floor.findings()).extracting(Finding::pointer).containsExactly("/pricing");
        assertThat(messages(floor, "fr")).containsExactly(
                "Aucun pack juridictionnel GN en vigueur au 2026-12-19 : le tarif minimum RC ne peut pas être vérifié.");
        assertThat(messages(floor, "en")).containsExactly(
                "No GN jurisdiction pack in force on 2026-12-19: the compulsory liability minimum cannot be checked.");
        CheckResult taxes = result(results, "TAXES_AND_FEES");
        assertThat(taxes.findings()).extracting(Finding::pointer).containsExactly("");
        assertThat(messages(taxes, "fr")).containsExactly(
                "Aucun pack juridictionnel GN en vigueur au 2026-12-19 : les taxes et frais ne peuvent pas être résolus.");
        assertThat(messages(taxes, "en")).containsExactly(
                "No GN jurisdiction pack in force on 2026-12-19: taxes and fees cannot be resolved.");
    }

    @Test
    void un_pack_sans_tarif_minimum_pour_la_branche_fait_echouer_le_controle() {
        JurisdictionPack pack = pack(json -> json.putArray("motorLiabilityMinimums"));
        ObjectNode definition = autoParticulierWithPricing();
        ((ArrayNode) definition.get("pricing").get("coverages").get(0).get("steps")).remove(4);

        CheckResult floor = result(run(AUTO, definition, pack), "REGULATORY_FLOOR");

        assertThat(floor.findings()).extracting(Finding::pointer).contains("/pricing");
        assertThat(messages(floor, "fr")).contains(
                "Le pack GN 2000.1 ne fixe pas encore de tarif minimum RC pour la branche AUTOMOBILE (à saisir par la"
                        + " Direction Technique).");
        assertThat(messages(floor, "en")).contains(
                "The GN 2000.1 pack does not yet set a compulsory liability minimum for the AUTOMOBILE line (to be"
                        + " entered by the Technical Department).");
    }

    @Test
    void la_rc_doit_se_terminer_par_le_tarif_minimum_du_pack() {
        ObjectNode missing = autoParticulierWithPricing();
        ((ArrayNode) missing.get("pricing").get("coverages").get(0).get("steps")).remove(4);
        ObjectNode early = autoParticulierWithPricing();
        ArrayNode steps = (ArrayNode) early.get("pricing").get("coverages").get(0).get("steps");
        steps.insert(3, steps.remove(4));

        for (ObjectNode json : List.of(missing, early)) {
            CheckResult floor = result(run(AUTO, json), "REGULATORY_FLOOR");
            assertThat(floor.status()).isEqualTo(CheckStatus.FAILED);
            assertThat(floor.findings()).extracting(Finding::pointer).containsExactly("/pricing/coverages/0/steps");
            assertThat(messages(floor, "fr")).containsExactly(
                    "La garantie RC doit se terminer par le tarif minimum RC du pack (étape FLOOR, source"
                            + " JURISDICTION_PACK), appliqué après les autres étapes ; seules les étapes de durée"
                            + " (DURATION) peuvent le suivre.");
            assertThat(messages(floor, "en")).containsExactly(
                    "Coverage RC must end with the pack's compulsory liability minimum (FLOOR step, JURISDICTION_PACK"
                            + " source), applied after the other steps; only term steps (DURATION) may follow it.");
        }
    }

    @Test
    void la_duree_peut_suivre_le_tarif_minimum_du_pack() {
        List<CheckResult> results = run(AUTO, autoParticulierWithTerm());

        assertThat(result(results, "REGULATORY_FLOOR").status()).isEqualTo(CheckStatus.PASSED);
        assertThat(result(results, "PRICING").status()).isEqualTo(CheckStatus.PASSED);
    }

    @Test
    void une_etape_autre_que_la_duree_apres_le_tarif_minimum_est_signalee() {
        ObjectNode json = autoParticulierWithTerm();
        ((ArrayNode) json.get("pricing").get("coverages").get(0).get("steps")).addObject()
                .put("type", "COEFFICIENTS").putArray("factors").addObject()
                .put("code", "X").put("when", "true").put("factor", "0.5");

        CheckResult floor = result(run(AUTO, json), "REGULATORY_FLOOR");

        assertThat(floor.status()).isEqualTo(CheckStatus.FAILED);
        assertThat(floor.findings()).extracting(Finding::pointer).containsExactly("/pricing/coverages/0/steps");
    }

    @Test
    void une_rc_sans_composant_tarifaire_est_signalee() {
        ObjectNode json = autoParticulierWithPricing();
        ((ArrayNode) json.get("pricing").get("coverages")).remove(0);

        CheckResult floor = result(run(AUTO, json), "REGULATORY_FLOOR");

        assertThat(floor.findings()).extracting(Finding::pointer).containsExactly("/pricing/coverages");
        assertThat(messages(floor, "fr")).containsExactly(
                "La garantie RC n'a pas de composant tarifaire : il doit se terminer par le tarif minimum RC du pack"
                        + " (étape FLOOR, source JURISDICTION_PACK).");
        assertThat(messages(floor, "en")).containsExactly(
                "Coverage RC has no pricing component: it must end with the pack's compulsory liability minimum"
                        + " (FLOOR step, JURISDICTION_PACK source).");
    }

    @Test
    void le_tarif_minimum_rc_ne_concerne_pas_l_habitation() {
        ObjectNode json = autoParticulierWithPricing();
        ((ArrayNode) json.get("pricing").get("coverages").get(0).get("steps")).remove(4);

        CheckResult floor = result(run(HOME, json), "REGULATORY_FLOOR");

        assertThat(floor.status()).isEqualTo(CheckStatus.PASSED);
        assertThat(floor.findings()).isEmpty();
    }

    @Test
    void une_categorie_fiscale_inconnue_du_pack_est_signalee() {
        ObjectNode json = autoParticulierWithPricing();
        coverage(json, 0).put("taxCategory", "TSCA_RC");

        CheckResult taxes = result(run(AUTO, json), "TAXES_AND_FEES");

        assertThat(taxes.status()).isEqualTo(CheckStatus.FAILED);
        assertThat(taxes.findings()).extracting(Finding::pointer).containsExactly("/coverages/0/taxCategory");
        assertThat(messages(taxes, "fr")).containsExactly(
                "Catégorie fiscale TSCA_RC inconnue du pack GN 2000.1 ; catégories du pack : AUTO_DOMMAGES, AUTO_RC,"
                        + " MRH.");
        assertThat(messages(taxes, "en")).containsExactly(
                "Tax category TSCA_RC is unknown to the GN 2000.1 pack; pack categories: AUTO_DOMMAGES, AUTO_RC, MRH.");
    }

    @Test
    void un_pack_dans_une_autre_devise_ou_sans_cout_de_police_fait_echouer_les_taxes_et_frais() {
        ProductHeader dollars = new ProductHeader("AUTO-PART-GN", "AUTOMOBILE", "GN", CurrencyCode.USD);

        CheckResult currency = result(run(dollars, autoParticulierWithPricing()), "TAXES_AND_FEES");

        assertThat(currency.findings()).extracting(Finding::pointer).containsExactly("");
        assertThat(messages(currency, "fr")).containsExactly(
                "Le pack GN 2000.1 est en GNF et le produit en USD : la quittance ne peut pas être établie.");
        assertThat(messages(currency, "en")).containsExactly(
                "The GN 2000.1 pack is in GNF and the product in USD: the invoice cannot be drawn up.");

        JurisdictionPack noFees = pack(json -> json.putArray("policyFees"));
        CheckResult fees = result(run(AUTO, autoParticulierWithPricing(), noFees), "TAXES_AND_FEES");

        assertThat(fees.findings()).extracting(Finding::pointer).containsExactly("");
        assertThat(messages(fees, "fr")).containsExactly(
                "Le pack GN 2000.1 ne fixe pas encore de coût de police pour la branche AUTOMOBILE (à saisir par la"
                        + " Direction Technique).");
        assertThat(messages(fees, "en")).containsExactly(
                "The GN 2000.1 pack does not yet set a policy fee for the AUTOMOBILE line (to be entered by the"
                        + " Technical Department).");
    }

    @Test
    void le_pack_de_production_a_saisir_fait_echouer_un_produit_auto() {
        ObjectNode json = autoParticulierWithPricing();
        ((ArrayNode) json.get("pricing").get("coverages").get(0).get("steps")).remove(4);
        ((ObjectNode) json.get("pricing").get("tests").get(0).get("expected")).remove("invoiceTotal");

        List<CheckResult> results = run(AUTO, json, TestPacks.production());

        assertThat(result(results, "REGULATORY_FLOOR").status()).isEqualTo(CheckStatus.FAILED);
        assertThat(result(results, "TAXES_AND_FEES").status()).isEqualTo(CheckStatus.FAILED);
        assertThat(result(results, "PRICING").status()).isEqualTo(CheckStatus.PASSED);
    }
}
