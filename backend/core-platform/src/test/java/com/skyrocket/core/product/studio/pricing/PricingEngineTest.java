package com.skyrocket.core.product.studio.pricing;

import static com.skyrocket.core.product.studio.Fixtures.JSON;
import static com.skyrocket.core.product.studio.Fixtures.autoParticulierWithPricing;
import static com.skyrocket.core.product.studio.Fixtures.pricingStep;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;
import static org.assertj.core.api.Assertions.tuple;

import com.skyrocket.core.product.studio.Fixtures;
import com.skyrocket.core.product.studio.definition.DefinitionReader;
import com.skyrocket.core.product.studio.definition.ProductDefinition;
import com.skyrocket.core.product.studio.definition.StepType;
import com.skyrocket.kernel.error.BusinessException;
import com.skyrocket.kernel.error.ErrorCode;
import com.skyrocket.kernel.error.FieldViolation;
import com.skyrocket.kernel.money.CurrencyCode;
import com.skyrocket.core.referential.JurisdictionPack;
import com.skyrocket.core.referential.TestPacks;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

class PricingEngineTest {

    static Map<String, JsonNode> inputs(Object... pairs) {
        Map<String, JsonNode> inputs = new LinkedHashMap<>();
        for (int i = 0; i < pairs.length; i += 2) {
            inputs.put((String) pairs[i], JSON.valueToTree(pairs[i + 1]));
        }
        return inputs;
    }

    static Map<String, JsonNode> conakry() {
        return inputs("puissanceFiscale", 7, "energie", "ESSENCE", "zone", "CONAKRY", "valeurVenale", 5000000,
                "antivol", false);
    }

    static PricingResult price(ObjectNode json, CurrencyCode currency, PricingRequest request) {
        return price(json, guinea(currency, TestPacks.guinea()), request);
    }

    static PricingResult price(ObjectNode json, PricingContext context, PricingRequest request) {
        ProductDefinition definition = DefinitionReader.read(json);
        return PricingEngine.price(PricingCompiler.compile(definition, context), definition, context, request);
    }

    static PricingContext guinea(CurrencyCode currency, JurisdictionPack pack) {
        return new PricingContext(currency, "AUTOMOBILE", "GN", LocalDate.parse("2026-12-19"), pack);
    }

    static PricingContext guinea(JurisdictionPack pack) {
        return guinea(CurrencyCode.GNF, pack);
    }

    /** Formule TIERS réduite à la RC, dont la prime nette vaut {@code premium} (expression CEL). */
    static ObjectNode rcOnly(String premium) {
        ObjectNode json = autoParticulierWithPricing();
        ArrayNode steps = (ArrayNode) json.get("pricing").get("coverages").get(0).get("steps");
        steps.removeAll();
        steps.addObject().put("type", "FORMULA").put("expression", premium).put("into", "premium");
        Fixtures.planCoverages(json, 0).remove(1);
        return json;
    }

    static PricingRequest tiers(int power) {
        return new PricingRequest("TIERS", List.of(), inputs("puissanceFiscale", power, "energie", "ESSENCE", "zone",
                "CONAKRY", "valeurVenale", 5000000, "antivol", false));
    }

    static PricingResult price(ObjectNode json, PricingRequest request) {
        return price(json, CurrencyCode.GNF, request);
    }

    @Test
    void la_formule_tiers_a_conakry_donne_la_prime_de_chaque_garantie_et_sa_trace() {
        PricingResult result = price(autoParticulierWithPricing(), new PricingRequest("TIERS", List.of(), conakry()));

        assertThat(result.currency()).isEqualTo(CurrencyCode.GNF);
        assertThat(result.coverages())
                .extracting(CoveragePremium::coverage, premium -> premium.premium().toPlainString())
                .containsExactly(tuple("RC", "120000"), tuple("DEFENSE_RECOURS", "15000"));
        assertThat(result.total().toPlainString()).isEqualTo("135000");
        List<TraceStep> trace = result.coverages().getFirst().trace();
        assertThat(trace).extracting(TraceStep::type)
                .containsExactly(StepType.TABLE, StepType.FORMULA, StepType.COEFFICIENTS, StepType.FLOOR, StepType.FLOOR);
        assertThat(trace.get(4).source()).isEqualTo("JURISDICTION_PACK");
        assertThat(trace.getFirst().table()).isEqualTo("RC_BASE");
        assertThat(trace.getFirst().into()).isEqualTo("base");
        assertThat(trace.getFirst().rows()).containsExactly(0);
        assertThat(trace.getFirst().value()).isEqualByComparingTo("100000");
        assertThat(trace.get(2).factors()).containsExactly("ZONE_CONAKRY");
        assertThat(trace.get(2).value()).isEqualByComparingTo("120000");
        assertThat(trace.get(3).into()).isEqualTo("premium");
    }

    @Test
    void une_option_demandee_s_ajoute_aux_garanties_incluses() {
        PricingResult result = price(autoParticulierWithPricing(), new PricingRequest(
                "TIERS_PLUS",
                List.of("VOL"),
                inputs("puissanceFiscale", 5, "energie", "DIESEL", "zone", "INTERIEUR", "valeurVenale", 1000000,
                        "antivol", true)));

        assertThat(result.coverages()).extracting(CoveragePremium::coverage)
                .containsExactly("RC", "DEFENSE_RECOURS", "BRIS_GLACES", "VOL");
        CoveragePremium theft = result.coverages().getLast();
        assertThat(theft.premium().toPlainString()).as("plancher de 30 000 sur 10 000").isEqualTo("30000");
        assertThat(theft.trace().getLast().value()).isEqualByComparingTo("30000");
    }

    @Test
    void une_option_absente_de_la_formule_est_refusee() {
        BusinessException error = catchThrowableOfType(BusinessException.class, () -> price(
                autoParticulierWithPricing(), new PricingRequest("TIERS", List.of("BRIS_GLACES"), conakry())));

        assertThat(error.code()).isEqualTo(ErrorCode.VALIDATION_FAILED);
        assertThat(error.violations())
                .extracting(FieldViolation::pointer, FieldViolation::code)
                .containsExactly(tuple("/options/0", "UNKNOWN_VALUE"));
    }

    @Test
    void chaque_entree_fausse_est_signalee_a_son_emplacement() {
        Map<String, JsonNode> inputs = conakry();
        inputs.remove("antivol");
        inputs.put("couleur", JSON.valueToTree("ROUGE"));
        inputs.put("puissanceFiscale", JSON.valueToTree("7"));
        inputs.put("energie", JSON.valueToTree("GPL"));
        inputs.put("valeurVenale", JSON.valueToTree(-1));

        BusinessException error = catchThrowableOfType(BusinessException.class, () -> price(
                autoParticulierWithPricing(), new PricingRequest("TIERS", List.of(), inputs)));

        assertThat(error.violations())
                .extracting(FieldViolation::pointer, FieldViolation::code)
                .containsExactlyInAnyOrder(
                        tuple("/inputs/antivol", "REQUIRED"),
                        tuple("/inputs/couleur", "UNKNOWN_FIELD"),
                        tuple("/inputs/puissanceFiscale", "INVALID_TYPE"),
                        tuple("/inputs/energie", "UNKNOWN_VALUE"),
                        tuple("/inputs/valeurVenale", "OUT_OF_RANGE"));
        assertThat(error.violations().stream().filter(v -> v.pointer().equals("/inputs/energie")).findFirst()
                        .orElseThrow().message().in("en"))
                .contains("ESSENCE");
    }

    @Test
    void une_formule_inconnue_est_refusee() {
        BusinessException error = catchThrowableOfType(BusinessException.class, () -> price(
                autoParticulierWithPricing(), new PricingRequest("PREMIUM", List.of(), conakry())));

        assertThat(error.violations())
                .extracting(FieldViolation::pointer, FieldViolation::code)
                .containsExactly(tuple("/plan", "UNKNOWN_VALUE"));
    }

    @Test
    void une_division_par_zero_echoue_sur_son_etape() {
        ObjectNode json = autoParticulierWithPricing();
        pricingStep(json, 0, 1).put("expression", "base / 0.0");

        PricingFailure failure = catchThrowableOfType(
                PricingFailure.class, () -> price(json, new PricingRequest("TIERS", List.of(), conakry())));

        assertThat(failure.pointer()).isEqualTo("/pricing/coverages/0/steps/1");
        assertThat(failure.message().in("en")).contains("finite");
    }

    @Test
    void une_prime_negative_echoue_sur_sa_garantie() {
        ObjectNode json = autoParticulierWithPricing();
        pricingStep(json, 1, 0).put("expression", "-15000.0");

        PricingFailure failure = catchThrowableOfType(
                PricingFailure.class, () -> price(json, new PricingRequest("TIERS", List.of(), conakry())));

        assertThat(failure.pointer()).isEqualTo("/pricing/coverages/1");
        assertThat(failure.message().in("fr")).contains("DEFENSE_RECOURS").contains("négative");
    }

    @Test
    void la_prime_s_arrondit_a_la_precision_de_la_devise() {
        ObjectNode json = autoParticulierWithPricing();
        pricingStep(json, 4, 0).put("expression", "valeurVenale * 0.25");
        Map<String, JsonNode> inputs = conakry();
        inputs.put("valeurVenale", JSON.valueToTree(2.5));
        inputs.put("puissanceFiscale", JSON.valueToTree(10));

        BigDecimal gnf = price(json, CurrencyCode.GNF, new PricingRequest("TOUS_RISQUES", List.of(), inputs))
                .coverages().getLast().premium();
        BigDecimal usd = price(json, CurrencyCode.USD, new PricingRequest("TOUS_RISQUES", List.of(), inputs))
                .coverages().getLast().premium();

        assertThat(gnf.toPlainString()).isEqualTo("1");
        assertThat(usd.toPlainString()).isEqualTo("0.63");
    }

    @Test
    void un_modele_non_executable_ne_tarife_pas() {
        ObjectNode json = autoParticulierWithPricing();
        pricingStep(json, 0, 1).put("expression", "base * 2");

        PricingFailure failure = catchThrowableOfType(
                PricingFailure.class, () -> price(json, new PricingRequest("TIERS", List.of(), conakry())));

        assertThat(failure.pointer()).isEqualTo("/pricing");
    }

    @Test
    void une_formule_qui_cite_une_garantie_absente_de_la_definition_echoue_avec_son_pointeur() {
        ObjectNode json = autoParticulierWithPricing();
        int position = Fixtures.planCoverages(json, 0).size();
        Fixtures.planCoverages(json, 0).addObject().put("coverageCode", "BRIS_DE_GLACE").put("inclusion", "INCLUDED");

        PricingFailure failure = catchThrowableOfType(
                PricingFailure.class, () -> price(json, new PricingRequest("TIERS", List.of(), conakry())));

        assertThat(failure.pointer()).isEqualTo("/plans/0/coverages/" + position + "/coverageCode");
        assertThat(failure.message().in("fr")).contains("BRIS_DE_GLACE");
        assertThat(failure.message().in("en")).contains("BRIS_DE_GLACE");
    }

    @Test
    void la_quittance_de_la_formule_tiers_ajoute_cout_de_police_et_taxes() {
        PricingResult result = price(autoParticulierWithPricing(), guinea(TestPacks.guinea()), tiers(7));

        assertThat(result.total()).isEqualByComparingTo("135000");
        assertThat(result.pack().id()).isEqualTo("GN 2000.1");
        Invoice invoice = result.invoice();
        assertThat(invoice.netPremium()).isEqualByComparingTo("135000");
        assertThat(invoice.policyFee()).isEqualByComparingTo("5000");
        assertThat(invoice.taxes())
                .extracting(TaxLine::code, line -> line.base().toPlainString(), line -> line.amount().toPlainString())
                .containsExactly(tuple("TAXE_CONTRATS", "140000", "14000"), tuple("CONTRIBUTION_FGA", "120000", "3000"));
        assertThat(invoice.taxes().getFirst().rate()).isEqualByComparingTo("0.10");
        assertThat(invoice.taxes().getFirst().label()).containsKey("fr");
        assertThat(invoice.rounding()).isEqualByComparingTo("0");
        assertThat(invoice.total().toPlainString()).isEqualTo("157000");
    }

    @Test
    void l_arrondi_de_la_quittance_porte_le_ttc_a_la_centaine() {
        Invoice up = price(rcOnly("150000.0"), guinea(TestPacks.guinea()), tiers(7)).invoice();

        assertThat(up.taxes()).extracting(line -> line.amount().toPlainString()).containsExactly("15500", "3750");
        assertThat(up.rounding().toPlainString()).isEqualTo("50");
        assertThat(up.total().toPlainString()).isEqualTo("174300");

        Invoice down = price(rcOnly("149991.0"), guinea(TestPacks.guinea()), tiers(7)).invoice();

        assertThat(down.taxes()).extracting(line -> line.base().toPlainString(), line -> line.amount().toPlainString())
                .containsExactly(tuple("154991", "15499"), tuple("149991", "3750"));
        assertThat(down.rounding().toPlainString()).isEqualTo("-40");
        assertThat(down.total().toPlainString()).isEqualTo("174200");
    }

    @Test
    void un_pack_sans_arrondi_laisse_le_sous_total() {
        ObjectNode pack = TestPacks.json("GN/2000.1.json");
        pack.remove("invoiceRounding");

        Invoice invoice = price(rcOnly("150000.0"), guinea(TestPacks.read(pack)), tiers(7)).invoice();

        assertThat(invoice.rounding()).isEqualByComparingTo("0");
        assertThat(invoice.total().toPlainString()).isEqualTo("174250");
    }

    @Test
    void sans_pack_ou_dans_une_autre_devise_il_n_y_a_pas_de_quittance() {
        PricingResult usd = price(autoParticulierWithPricing(), guinea(CurrencyCode.USD, TestPacks.guinea()), tiers(7));

        assertThat(usd.invoice()).isNull();

        ObjectNode withoutPackFloor = autoParticulierWithPricing();
        ((ArrayNode) withoutPackFloor.get("pricing").get("coverages").get(0).get("steps")).remove(4);
        PricingResult none = price(withoutPackFloor, guinea(null), tiers(7));

        assertThat(none.pack()).isNull();
        assertThat(none.invoice()).isNull();
        assertThat(none.total()).isEqualByComparingTo("135000");
        assertThat(none.coverages()).extracting(premium -> premium.premium().toPlainString())
                .containsExactly("120000", "15000");
    }

    @Test
    void une_categorie_fiscale_inconnue_du_pack_n_est_pas_taxee() {
        ObjectNode json = autoParticulierWithPricing();
        Fixtures.coverage(json, 0).put("taxCategory", "TSCA_RC");

        Invoice invoice = price(json, guinea(TestPacks.guinea()), tiers(7)).invoice();

        assertThat(invoice.taxes())
                .extracting(TaxLine::code, line -> line.base().toPlainString(), line -> line.amount().toPlainString())
                .containsExactly(tuple("TAXE_CONTRATS", "20000", "2000"));
        assertThat(invoice.total().toPlainString()).isEqualTo("142000");
    }

    @Test
    void une_garantie_sans_categorie_fiscale_n_est_pas_taxee() {
        ObjectNode json = rcOnly("150000.0");
        Fixtures.coverage(json, 0).remove("taxCategory");

        Invoice invoice = price(json, guinea(TestPacks.guinea()), tiers(7)).invoice();

        // Seul le coût de police (5 000) entre dans l'assiette de la taxe qui l'inclut.
        assertThat(invoice.taxes())
                .extracting(TaxLine::code, line -> line.base().toPlainString(), line -> line.amount().toPlainString())
                .containsExactly(tuple("TAXE_CONTRATS", "5000", "500"));
        assertThat(invoice.total().toPlainString()).isEqualTo("155500");
    }

    @Test
    void le_tarif_minimum_rc_du_pack_releve_une_prime_trop_basse() {
        ObjectNode json = rcOnly("30000.0");
        ((ArrayNode) json.get("pricing").get("coverages").get(0).get("steps")).addObject()
                .put("type", "FLOOR").put("source", "JURISDICTION_PACK");

        PricingResult result = price(json, guinea(TestPacks.guinea()), tiers(10));

        assertThat(result.coverages().getFirst().premium()).isEqualByComparingTo("60000");
        TraceStep floor = result.coverages().getFirst().trace().get(1);
        assertThat(floor.type()).isEqualTo(StepType.FLOOR);
        assertThat(floor.source()).isEqualTo("JURISDICTION_PACK");
        assertThat(floor.table()).isEqualTo("RC_MIN_AUTO");
        assertThat(floor.rows()).containsExactly(1);
        assertThat(floor.value()).isEqualByComparingTo("60000");
        assertThat(result.coverages().getFirst().trace().getFirst().source()).isNull();
    }

    @Test
    void une_table_du_pack_sans_ligne_applicable_echoue_a_l_etape() {
        ObjectNode pack = TestPacks.json("GN/2000.1.json");
        ObjectNode table = (ObjectNode) pack.get("motorLiabilityMinimums").get(0).get("table");
        table.put("hitPolicy", "UNIQUE");
        ((ArrayNode) table.get("rows")).remove(2);
        ObjectNode json = rcOnly("30000.0");
        ((ArrayNode) json.get("pricing").get("coverages").get(0).get("steps")).addObject()
                .put("type", "FLOOR").put("source", "JURISDICTION_PACK");

        PricingFailure failure = catchThrowableOfType(
                PricingFailure.class, () -> price(json, guinea(TestPacks.read(pack)), tiers(15)));

        assertThat(failure.pointer()).isEqualTo("/pricing/coverages/0/steps/1");
        assertThat(failure.message().in("fr")).contains("RC_MIN_AUTO").contains("puissanceFiscale = 15");
    }
}
