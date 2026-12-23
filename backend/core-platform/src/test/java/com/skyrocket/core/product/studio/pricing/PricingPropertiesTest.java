package com.skyrocket.core.product.studio.pricing;

import static com.skyrocket.core.product.studio.Fixtures.autoParticulierWithPricing;
import static org.assertj.core.api.Assertions.assertThat;

import com.skyrocket.core.referential.TestPacks;
import com.skyrocket.core.product.studio.checks.Finding;
import com.skyrocket.core.product.studio.definition.DefinitionReader;
import com.skyrocket.core.product.studio.definition.ProductDefinition;
import com.skyrocket.kernel.money.CurrencyCode;
import java.time.LocalDate;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/** Tests de propriétés (§4.3) : la prime évolue dans le sens attendu quand une variable numérique augmente. */
class PricingPropertiesTest {

    static final PricingContext CONTEXT = new PricingContext(
            CurrencyCode.GNF, "AUTOMOBILE", "GN", LocalDate.parse("2026-12-19"), TestPacks.guinea());

    /** Ajoute une propriété au modèle de la fixture. */
    static ObjectNode property(
            ObjectNode json, String code, String test, String variable, String target, String direction,
            double... values) {
        ObjectNode pricing = (ObjectNode) json.get("pricing");
        ArrayNode properties = pricing.has("properties")
                ? (ArrayNode) pricing.get("properties")
                : pricing.putArray("properties");
        ObjectNode property = properties.addObject().put("code", code);
        property.putObject("label").put("fr", "Propriété " + code).put("en", "Property " + code);
        property.put("test", test).put("variable", variable);
        ArrayNode list = property.putArray("values");
        for (double value : values) {
            list.add(value);
        }
        return property.put("target", target).put("direction", direction);
    }

    static CompiledPricing compile(ObjectNode json) {
        return PricingCompiler.compile(DefinitionReader.read(json), CONTEXT);
    }

    static TestReport run(ObjectNode json) {
        ProductDefinition definition = DefinitionReader.read(json);
        return PricingTests.run(PricingCompiler.compile(definition, CONTEXT), definition, CONTEXT);
    }

    @Test
    void les_proprietes_se_lisent_et_se_reecrivent() {
        ObjectNode json = autoParticulierWithPricing();
        property(json, "PUISSANCE", "TIERS_CONAKRY", "puissanceFiscale", "TOTAL", "NON_DECREASING", 5, 8, 12.5);

        ProductDefinition definition = DefinitionReader.read(json);
        var written = DefinitionReader.write(definition).get("pricing").get("properties").get(0);

        assertThat(definition.pricing().properties()).hasSize(1);
        assertThat(definition.pricing().properties().getFirst().values())
                .extracting(java.math.BigDecimal::toPlainString).containsExactly("5", "8", "12.5");
        assertThat(written.get("values").toString()).isEqualTo("[5,8,12.5]");
        assertThat(written.get("direction").asString()).isEqualTo("NON_DECREASING");
        assertThat(DefinitionReader.read(DefinitionReader.write(definition))).isEqualTo(definition);
    }

    @Test
    void une_propriete_respectee_passe() {
        ObjectNode json = autoParticulierWithPricing();
        property(json, "PUISSANCE", "TIERS_CONAKRY", "puissanceFiscale", "TOTAL", "NON_DECREASING", 5, 8, 12);

        TestReport report = run(json);

        assertThat(report.properties()).singleElement().satisfies(outcome -> {
            assertThat(outcome.code()).isEqualTo("PUISSANCE");
            assertThat(outcome.passed()).isTrue();
            assertThat(outcome.findings()).isEmpty();
        });
        assertThat(report.passed()).isTrue();
    }

    @Test
    void une_propriete_violee_nomme_la_paire_et_les_primes() {
        ObjectNode json = autoParticulierWithPricing();
        property(json, "PUISSANCE", "TIERS_CONAKRY", "puissanceFiscale", "TOTAL", "NON_INCREASING", 5, 8, 12);

        TestReport report = run(json);

        PropertyOutcome outcome = report.properties().getFirst();
        assertThat(outcome.passed()).isFalse();
        assertThat(outcome.findings()).singleElement().satisfies(finding -> {
            assertThat(finding.pointer()).isEqualTo("/pricing/properties/0");
            assertThat(finding.message().in("fr"))
                    .contains("Propriété PUISSANCE")
                    .contains("135000 pour puissanceFiscale = 5")
                    .contains("195000 pour 8")
                    .contains("ne devait pas augmenter");
            assertThat(finding.message().in("en")).contains("must not increase");
        });
        assertThat(report.passed()).isFalse();
        assertThat(report.findings()).extracting(Finding::pointer).contains("/pricing/properties/0");
    }

    @Test
    void une_propriete_sur_une_garantie_compare_sa_prime() {
        ObjectNode json = autoParticulierWithPricing();
        property(json, "VOL", "TOUS_RISQUES", "valeurVenale", "VOL", "NON_DECREASING", 10000000, 20000000);
        property(json, "VOL_BAISSE", "TOUS_RISQUES", "valeurVenale", "VOL", "NON_INCREASING", 10000000, 20000000);
        property(json, "DOMMAGES_TIERS", "TIERS_CONAKRY", "valeurVenale", "DOMMAGES", "NON_DECREASING", 1, 2);

        TestReport report = run(json);

        assertThat(report.properties()).extracting(PropertyOutcome::passed).containsExactly(true, false, false);
        assertThat(report.properties().get(1).findings().getFirst().message().in("fr"))
                .contains("prime de VOL 150000 pour valeurVenale = 10000000, puis 300000 pour 20000000");
        assertThat(report.properties().get(2).findings().getFirst().message().in("fr"))
                .contains("DOMMAGES n'est pas tarifée");
    }

    @Test
    void une_valeur_hors_des_bornes_est_un_constat_qui_la_nomme() {
        ObjectNode json = autoParticulierWithPricing();
        property(json, "PUISSANCE", "TIERS_CONAKRY", "puissanceFiscale", "TOTAL", "NON_DECREASING", 5, 60);

        PropertyOutcome outcome = run(json).properties().getFirst();

        assertThat(outcome.passed()).isFalse();
        assertThat(outcome.findings().getFirst().message().in("fr")).contains("puissanceFiscale = 60");
    }

    @Test
    void une_propriete_mal_decrite_est_un_constat_tests_qui_n_empeche_pas_de_tarifer() {
        ObjectNode json = autoParticulierWithPricing();
        property(json, "MAL", "INCONNU", "energie", "INCONNUE", "NON_DECREASING", 5);
        property(json, "DESORDRE", "TIERS_CONAKRY", "puissanceFiscale", "TOTAL", "NON_DECREASING", 10, 5);
        property(json, "DESORDRE", "TIERS_CONAKRY", "inconnue", "TOTAL", "NON_DECREASING", 1, 2);

        TestReport report = run(json);

        assertThat(compile(json).executable()).isTrue();
        assertThat(report.outcomes()).allSatisfy(outcome -> assertThat(outcome.passed()).isTrue());
        assertThat(report.properties()).extracting(PropertyOutcome::passed).containsOnly(false);
        assertThat(report.properties()).flatExtracting(PropertyOutcome::findings).extracting(Finding::pointer)
                .containsExactly(
                        "/pricing/properties/0/test",
                        "/pricing/properties/0/variable",
                        "/pricing/properties/0/values",
                        "/pricing/properties/0/target",
                        "/pricing/properties/1/values",
                        "/pricing/properties/2/code",
                        "/pricing/properties/2/variable");
        assertThat(report.properties().getFirst().findings().get(1).message().in("fr")).contains("numérique");
        assertThat(report.properties().get(1).findings().getFirst().message().in("fr")).contains("croissant");
        assertThat(report.passed()).isFalse();
    }
}
