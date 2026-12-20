package com.skyrocket.core.product.studio.pricing;

import static com.skyrocket.core.product.studio.Fixtures.autoParticulierWithPricing;
import static com.skyrocket.core.product.studio.Fixtures.pricingTable;
import static org.assertj.core.api.Assertions.assertThat;

import com.skyrocket.core.product.studio.definition.DefinitionReader;
import com.skyrocket.core.product.studio.definition.ProductDefinition;
import com.skyrocket.core.product.studio.pricing.PricingRegression.Side;
import com.skyrocket.core.product.studio.pricing.RegressionReport.Amounts;
import com.skyrocket.core.product.studio.pricing.RegressionReport.Case;
import com.skyrocket.core.product.studio.pricing.RegressionReport.Source;
import com.skyrocket.core.product.studio.pricing.RegressionReport.Status;
import com.skyrocket.core.referential.TestPacks;
import com.skyrocket.kernel.money.CurrencyCode;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.Map;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

class PricingRegressionTest {

    static final PricingContext CONTEXT =
            new PricingContext(CurrencyCode.GNF, "AUTOMOBILE", "GN", LocalDate.parse("2026-12-19"), TestPacks.guinea());

    static Side side(String number, ObjectNode json) {
        ProductDefinition definition = DefinitionReader.read(json);
        return new Side(number, PricingCompiler.compile(definition, CONTEXT), definition, CONTEXT);
    }

    static ArrayNode tests(ObjectNode json) {
        return (ArrayNode) json.get("pricing").get("tests");
    }

    static Case named(RegressionReport report, String code) {
        return report.cases().stream().filter(c -> c.code().equals(code)).findFirst().orElseThrow();
    }

    static ObjectNode withRcRow0(int result) {
        ObjectNode json = autoParticulierWithPricing();
        ((ObjectNode) pricingTable(json, 0).get("rows").get(0)).put("result", String.valueOf(result));
        return json;
    }

    @Test
    void deux_modeles_identiques_donnent_des_cas_inchanges() {
        RegressionReport report =
                PricingRegression.compare(side("1.0", autoParticulierWithPricing()), side("0.9", autoParticulierWithPricing()));

        assertThat(report.cases()).extracting(Case::code).containsExactly("TIERS_CONAKRY", "TIERS_PLUS_VOL", "TOUS_RISQUES");
        assertThat(report.cases()).extracting(Case::status).containsOnly(Status.UNCHANGED);
        assertThat(report.cases()).extracting(Case::source).containsOnly(Source.BOTH);
        Case first = report.cases().getFirst();
        assertThat(first.totalGap()).isEqualByComparingTo("0");
        assertThat(first.totalRate()).isEqualTo(new BigDecimal("0.0000"));
        assertThat(first.version().total()).isEqualByComparingTo("135000");
        assertThat(first.label().fr()).isEqualTo("Tiers, essence, Conakry");
        assertThat(report.findings()).isEmpty();
        assertThat(report.summary().cases()).isEqualTo(3);
        assertThat(report.summary().unchanged()).isEqualTo(3);
        assertThat(report.summary().largestIncrease()).isNull();
        assertThat(report.summary().largestDecrease()).isNull();
    }

    @Test
    void une_hausse_de_la_table_donne_le_cas_en_hausse_avec_son_taux() {
        RegressionReport report =
                PricingRegression.compare(side("1.0", withRcRow0(110000)), side("0.9", autoParticulierWithPricing()));

        Case conakry = named(report, "TIERS_CONAKRY");
        assertThat(conakry.status()).isEqualTo(Status.INCREASED);
        assertThat(conakry.against().total()).isEqualByComparingTo("135000");
        assertThat(conakry.version().total()).isEqualByComparingTo("147000");
        assertThat(conakry.totalGap()).isEqualByComparingTo("12000");
        assertThat(conakry.totalRate())
                .isEqualTo(new BigDecimal("12000").divide(new BigDecimal("135000"), 4, RoundingMode.HALF_EVEN));
        assertThat(conakry.version().invoiceTotal()).isNotNull();
        assertThat(conakry.invoiceGap()).isPositive();
        assertThat(named(report, "TIERS_PLUS_VOL").status()).isEqualTo(Status.UNCHANGED);
        assertThat(named(report, "TOUS_RISQUES").status()).isEqualTo(Status.UNCHANGED);
        assertThat(report.summary().increased()).isEqualTo(1);
        assertThat(report.summary().unchanged()).isEqualTo(2);
        assertThat(report.summary().largestIncrease()).isEqualTo(conakry.totalRate());
    }

    @Test
    void une_baisse_donne_decreased_et_largest_decrease() {
        RegressionReport report =
                PricingRegression.compare(side("1.0", withRcRow0(90000)), side("0.9", autoParticulierWithPricing()));

        Case conakry = named(report, "TIERS_CONAKRY");
        assertThat(conakry.status()).isEqualTo(Status.DECREASED);
        assertThat(conakry.totalGap()).isNegative();
        assertThat(report.summary().decreased()).isEqualTo(1);
        assertThat(report.summary().largestDecrease()).isEqualTo(conakry.totalRate());
        assertThat(report.summary().largestIncrease()).isNull();
    }

    @Test
    void un_cas_present_d_un_seul_cote_est_joue_sur_les_deux() {
        ObjectNode version = autoParticulierWithPricing();
        ObjectNode extra = (ObjectNode) tests(version).get(0).deepCopy();
        extra.put("code", "TIERS_BIS");
        tests(version).add(extra);

        RegressionReport report = PricingRegression.compare(side("1.0", version), side("0.9", autoParticulierWithPricing()));

        Case bis = named(report, "TIERS_BIS");
        assertThat(report.cases()).hasSize(4);
        assertThat(bis.source()).isEqualTo(Source.VERSION);
        assertThat(bis.status()).isEqualTo(Status.UNCHANGED);
        assertThat(bis.against().total()).isEqualByComparingTo("135000");

        RegressionReport reverse = PricingRegression.compare(side("0.9", autoParticulierWithPricing()), side("1.0", version));
        assertThat(named(reverse, "TIERS_BIS").source()).isEqualTo(Source.AGAINST);
        assertThat(reverse.cases()).extracting(Case::code).last().isEqualTo("TIERS_BIS");
    }

    @Test
    void un_cas_qui_cite_une_formule_absente_de_l_autre_version_n_est_pas_comparable() {
        ObjectNode against = autoParticulierWithPricing();
        ((ArrayNode) against.get("plans")).remove(2);
        tests(against).remove(2);

        RegressionReport report = PricingRegression.compare(side("1.0", autoParticulierWithPricing()), side("0.9", against));

        Case all = named(report, "TOUS_RISQUES");
        assertThat(all.source()).isEqualTo(Source.VERSION);
        assertThat(all.status()).isEqualTo(Status.NOT_COMPARABLE);
        assertThat(all.against()).isNull();
        assertThat(all.version()).isNotNull();
        assertThat(all.totalGap()).isNull();
        assertThat(all.findings()).isNotEmpty();
        assertThat(all.findings().getFirst().message().in("fr")).startsWith("Version 0.9 : ");
        assertThat(all.findings().getFirst().message().in("en")).startsWith("Version 0.9: ");
        assertThat(report.summary().notComparable()).isEqualTo(1);
    }

    @Test
    void un_modele_non_executable_rend_tous_les_cas_incomparables() {
        Side unreadable = new Side("0.9", new CompiledPricing(null, Map.of(), Map.of(), null, null, java.util.List.of()), null, CONTEXT);

        RegressionReport report = PricingRegression.compare(side("1.0", autoParticulierWithPricing()), unreadable);

        assertThat(report.cases()).hasSize(3);
        assertThat(report.cases()).extracting(Case::status).containsOnly(Status.NOT_COMPARABLE);
        assertThat(report.cases()).allSatisfy(c -> assertThat(c.against()).isNull());
        assertThat(report.findings()).hasSize(1);
        assertThat(report.findings().getFirst().message().in("fr"))
                .isEqualTo("La version 0.9 n'a pas de modèle tarifaire exécutable.");
        assertThat(report.summary().notComparable()).isEqualTo(3);
    }

    @Test
    void un_total_de_reference_nul_donne_un_taux_absent() {
        Amounts zero = new Amounts(Map.of("RC", BigDecimal.ZERO), BigDecimal.ZERO, null);
        Amounts some = new Amounts(Map.of("RC", new BigDecimal("1000")), new BigDecimal("1000"), null);

        assertThat(PricingRegression.rate(new BigDecimal("1000"), zero.total())).isNull();
        assertThat(PricingRegression.status(some, zero)).isEqualTo(Status.INCREASED);
    }

    @Test
    void une_redistribution_entre_garanties_donne_changed() {
        Amounts against = new Amounts(
                Map.of("RC", new BigDecimal("100"), "VOL", new BigDecimal("50")), new BigDecimal("150"), null);
        Amounts version = new Amounts(
                Map.of("RC", new BigDecimal("90"), "VOL", new BigDecimal("60")), new BigDecimal("150"), null);
        Amounts taxed = new Amounts(against.coverages(), against.total(), new BigDecimal("170"));
        Amounts otherTax = new Amounts(against.coverages(), against.total(), new BigDecimal("171"));
        Amounts sameScale = new Amounts(
                Map.of("RC", new BigDecimal("100.00"), "VOL", new BigDecimal("50")), new BigDecimal("150.0"), null);

        assertThat(PricingRegression.status(version, against)).isEqualTo(Status.CHANGED);
        assertThat(PricingRegression.status(otherTax, taxed)).isEqualTo(Status.CHANGED);
        assertThat(PricingRegression.status(sameScale, against)).isEqualTo(Status.UNCHANGED);
    }
}
