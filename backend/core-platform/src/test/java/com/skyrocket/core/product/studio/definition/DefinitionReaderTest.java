package com.skyrocket.core.product.studio.definition;

import static com.skyrocket.core.product.studio.Fixtures.JSON;
import static com.skyrocket.core.product.studio.Fixtures.autoParticulier;
import static com.skyrocket.core.product.studio.Fixtures.autoParticulierWithPricing;
import static com.skyrocket.core.product.studio.Fixtures.pricingStep;
import static com.skyrocket.core.product.studio.Fixtures.pricingTable;
import static com.skyrocket.core.product.studio.Fixtures.coverage;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;
import static org.assertj.core.api.Assertions.tuple;

import com.skyrocket.kernel.error.BusinessException;
import com.skyrocket.kernel.error.ErrorCode;
import com.skyrocket.kernel.error.FieldViolation;
import com.skyrocket.kernel.money.CurrencyCode;
import java.math.BigDecimal;
import java.util.List;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

class DefinitionReaderTest {

    static BusinessException invalid(ObjectNode json) {
        return catchThrowableOfType(BusinessException.class, () -> DefinitionReader.read(json));
    }

    @Test
    void la_definition_auto_particulier_se_lit_et_s_ecrit_a_l_identique() {
        ObjectNode json = autoParticulier();

        ProductDefinition definition = DefinitionReader.read(json);

        assertThat(definition.name().fr()).isEqualTo("Auto Particulier Guinée");
        assertThat(definition.plans()).extracting(Plan::code).containsExactly("TIERS", "TIERS_PLUS", "TOUS_RISQUES");
        assertThat(definition.coverages())
                .extracting(Coverage::code)
                .containsExactly("RC", "DEFENSE_RECOURS", "BRIS_GLACES", "VOL", "DOMMAGES");
        Coverage rc = definition.coverages().getFirst();
        assertThat(rc.nature()).isEqualTo(CoverageNature.LIABILITY);
        assertThat(rc.mandatoryByLaw()).isTrue();
        assertThat(rc.limits()).singleElement().satisfies(limit -> {
            assertThat(limit.basis()).isEqualTo(LimitBasis.PER_CLAIM);
            assertThat(limit.type()).isEqualTo(LimitType.UNLIMITED);
        });
        Deductible glass = definition.coverages().get(2).deductibles().getFirst();
        assertThat(glass.type()).isEqualTo(DeductibleType.FIXED);
        assertThat(glass.amount().amountAsString()).isEqualTo("50000");
        assertThat(glass.amount().currency()).isEqualTo(CurrencyCode.GNF);
        Deductible theft = definition.coverages().get(3).deductibles().getFirst();
        assertThat(theft.percentage()).isEqualByComparingTo(new BigDecimal("10"));
        assertThat(theft.minimum().amountAsString()).isEqualTo("250000");
        assertThat(definition.plans().get(1).coverages().getLast())
                .isEqualTo(new PlanCoverage("VOL", Inclusion.OPTIONAL));

        assertThat(DefinitionReader.write(definition)).isEqualTo(json);
    }

    @Test
    void une_nature_inconnue_est_signalee_a_son_emplacement() {
        ObjectNode json = autoParticulier();
        coverage(json, 0).put("nature", "FLOOD");

        BusinessException error = invalid(json);

        assertThat(error.code()).isEqualTo(ErrorCode.VALIDATION_FAILED);
        assertThat(error.violations())
                .extracting(FieldViolation::pointer, FieldViolation::code)
                .containsExactly(tuple("/coverages/0/nature", "UNKNOWN_VALUE"));
        assertThat(error.violations().getFirst().message().in("en")).contains("LIABILITY");
    }

    @Test
    void un_champ_inconnu_est_signale() {
        ObjectNode json = autoParticulier();
        json.put("foo", 1);

        assertThat(invalid(json).violations())
                .extracting(FieldViolation::pointer, FieldViolation::code)
                .containsExactly(tuple("/foo", "UNKNOWN_FIELD"));
    }

    @Test
    void trop_de_garanties_sont_refusees() {
        ObjectNode json = autoParticulier();
        var coverages = json.putArray("coverages");
        for (int i = 0; i < 101; i++) {
            coverages.add(coverage(autoParticulier(), 1).put("code", "G" + i));
        }

        assertThat(invalid(json).violations())
                .extracting(FieldViolation::pointer, FieldViolation::code)
                .containsExactly(tuple("/coverages", "TOO_MANY"));
    }

    @Test
    void toutes_les_erreurs_sont_signalees_ensemble() {
        ObjectNode json = autoParticulier();
        coverage(json, 0).put("code", "rc minuscule");
        coverage(json, 1).remove("name");
        coverage(json, 2).put("mandatoryByLaw", "oui");
        ((ObjectNode) json.get("name")).put("fr", "x".repeat(201));
        json.withArray("plans").add(JSON.createObjectNode().put("code", "BASE").put("nom", "Base"));

        assertThat(invalid(json).violations())
                .extracting(FieldViolation::pointer, FieldViolation::code)
                .containsExactlyInAnyOrder(
                        tuple("/name/fr", "TOO_LONG"),
                        tuple("/coverages/0/code", "INVALID_FORMAT"),
                        tuple("/coverages/1/name", "REQUIRED"),
                        tuple("/coverages/2/mandatoryByLaw", "INVALID_TYPE"),
                        tuple("/plans/3/name", "REQUIRED"),
                        tuple("/plans/3/nom", "UNKNOWN_FIELD"));
    }

    @Test
    void un_montant_decimal_en_gnf_se_lit_le_controle_des_montants_le_signale() {
        ObjectNode json = autoParticulier();
        ((ObjectNode) coverage(json, 2).get("deductibles").get(0).get("amount")).put("amount", "12.5");

        ProductDefinition definition = DefinitionReader.read(json);

        assertThat(definition.coverages().get(2).deductibles().getFirst().amount().amountAsString())
                .isEqualTo("12.5");
    }

    @Test
    void un_montant_illisible_est_refuse() {
        ObjectNode json = autoParticulier();
        ((ObjectNode) coverage(json, 2).get("deductibles").get(0).get("amount")).put("amount", "50 000");

        assertThat(invalid(json).violations())
                .extracting(FieldViolation::pointer, FieldViolation::code)
                .containsExactly(tuple("/coverages/2/deductibles/0/amount/amount", "INVALID_FORMAT"));
    }

    @Test
    void une_definition_minimale_ne_porte_que_le_nom() {
        ProductDefinition definition = DefinitionReader.read(
                (ObjectNode) JSON.readTree("{\"name\": {\"fr\": \"Nouveau produit\"}}"));

        assertThat(definition.coverages()).isEmpty();
        assertThat(definition.plans()).isEmpty();
        assertThat(definition.description()).isNull();
        assertThat(DefinitionReader.write(definition))
                .isEqualTo(JSON.readTree("{\"name\": {\"fr\": \"Nouveau produit\"}, \"coverages\": [], \"plans\": []}"));
    }

    @Test
    void la_racine_doit_etre_un_objet() {
        BusinessException error =
                catchThrowableOfType(BusinessException.class, () -> DefinitionReader.read(JSON.readTree("[]")));

        assertThat(error.violations())
                .extracting(FieldViolation::pointer, FieldViolation::code)
                .containsExactly(tuple("", "INVALID_TYPE"));
    }

    @Test
    void sans_modele_tarifaire_la_definition_n_en_porte_pas() {
        ProductDefinition definition = DefinitionReader.read(autoParticulier());

        assertThat(definition.pricing()).isNull();
        assertThat(DefinitionReader.write(definition).has("pricing")).isFalse();
    }

    @Test
    void le_modele_tarifaire_complet_se_lit_et_s_ecrit_a_l_identique() {
        ObjectNode json = autoParticulierWithPricing();

        PricingModel pricing = DefinitionReader.read(json).pricing();

        assertThat(pricing.variables())
                .extracting(PricingVariable::code, PricingVariable::type)
                .containsExactly(
                        tuple("puissanceFiscale", VariableType.NUMBER),
                        tuple("energie", VariableType.TEXT),
                        tuple("zone", VariableType.TEXT),
                        tuple("valeurVenale", VariableType.NUMBER),
                        tuple("antivol", VariableType.BOOLEAN));
        assertThat(pricing.variables().get(1).values()).containsExactly("ESSENCE", "DIESEL");
        assertThat(pricing.variables().getFirst().maximum()).isEqualByComparingTo("50");
        DecisionTable base = pricing.tables().getFirst();
        assertThat(base.hitPolicy()).isEqualTo(HitPolicy.UNIQUE);
        assertThat(base.inputs()).containsExactly("puissanceFiscale", "energie");
        assertThat(base.rows().get(2)).isEqualTo(new TableRow(List.of(">= 8", "-"), new BigDecimal("150000")));
        assertThat(pricing.tables().get(1).hitPolicy()).isEqualTo(HitPolicy.FIRST);
        CoveragePricing rc = pricing.coverages().getFirst();
        assertThat(rc.coverage()).isEqualTo("RC");
        assertThat(rc.steps()).extracting(PricingStep::type)
                .containsExactly(StepType.TABLE, StepType.FORMULA, StepType.COEFFICIENTS, StepType.FLOOR);
        assertThat(rc.steps().get(2).factors())
                .containsExactly(new Factor("ZONE_CONAKRY", "zone == 'CONAKRY'", new BigDecimal("1.2")));
        assertThat(rc.steps().get(3).minimum()).isEqualByComparingTo("50000");
        PricingTest second = pricing.tests().get(1);
        assertThat(second.plan()).isEqualTo("TIERS_PLUS");
        assertThat(second.options()).containsExactly("VOL");
        assertThat(second.inputs().get("puissanceFiscale").isNumber()).isTrue();
        assertThat(second.expectedCoverages()).containsEntry("VOL", new BigDecimal("80000"));
        assertThat(second.expectedTotal()).isEqualByComparingTo("230000");
        assertThat(second.tolerance()).isEqualByComparingTo("0");
        assertThat(pricing.tests().get(2).tolerance()).isEqualByComparingTo("1");

        assertThat(DefinitionReader.write(DefinitionReader.read(json))).isEqualTo(json);
    }

    @Test
    void une_politique_de_resultat_inconnue_est_signalee() {
        ObjectNode json = autoParticulierWithPricing();
        pricingTable(json, 0).put("hitPolicy", "PRIORITY");

        assertThat(invalid(json).violations())
                .extracting(FieldViolation::pointer, FieldViolation::code)
                .containsExactly(tuple("/pricing/tables/0/hitPolicy", "UNKNOWN_VALUE"));
    }

    @Test
    void un_type_d_etape_inconnu_est_signale() {
        ObjectNode json = autoParticulierWithPricing();
        pricingStep(json, 0, 0).put("type", "TAXES");

        assertThat(invalid(json).violations())
                .extracting(FieldViolation::pointer, FieldViolation::code)
                .containsExactly(tuple("/pricing/coverages/0/steps/0/type", "UNKNOWN_VALUE"));
    }

    @Test
    void un_champ_inconnu_du_modele_est_signale() {
        ObjectNode json = autoParticulierWithPricing();
        pricingTable(json, 1).put("foo", true);

        assertThat(invalid(json).violations())
                .extracting(FieldViolation::pointer, FieldViolation::code)
                .containsExactly(tuple("/pricing/tables/1/foo", "UNKNOWN_FIELD"));
    }

    @Test
    void une_table_de_plus_de_1000_lignes_est_refusee() {
        ObjectNode json = autoParticulierWithPricing();
        ArrayNode rows = (ArrayNode) pricingTable(json, 0).get("rows");
        while (rows.size() <= 1000) {
            rows.add(rows.get(0).deepCopy());
        }

        assertThat(invalid(json).violations())
                .extracting(FieldViolation::pointer, FieldViolation::code)
                .containsExactly(tuple("/pricing/tables/0/rows", "TOO_MANY"));
    }

    @Test
    void un_resultat_illisible_et_un_code_de_variable_mal_forme_sont_refuses() {
        ObjectNode json = autoParticulierWithPricing();
        ((ObjectNode) pricingTable(json, 0).get("rows").get(1)).put("result", "12,5");
        ((ObjectNode) json.get("pricing").get("variables").get(0)).put("code", "Puissance");

        assertThat(invalid(json).violations())
                .extracting(FieldViolation::pointer, FieldViolation::code)
                .containsExactlyInAnyOrder(
                        tuple("/pricing/variables/0/code", "INVALID_FORMAT"),
                        tuple("/pricing/tables/0/rows/1/result", "INVALID_FORMAT"));
    }

    @Test
    void une_cellule_ou_une_expression_invalide_se_lit_le_controle_la_signale() {
        ObjectNode json = autoParticulierWithPricing();
        ((ArrayNode) pricingTable(json, 0).get("rows").get(0).get("when")).set(0, "[1..5[ oups");
        pricingStep(json, 0, 1).put("expression", "base *");

        PricingModel pricing = DefinitionReader.read(json).pricing();

        assertThat(pricing.tables().getFirst().rows().getFirst().when()).first().isEqualTo("[1..5[ oups");
        assertThat(pricing.coverages().getFirst().steps().get(1).expression()).isEqualTo("base *");
    }

    @Test
    void un_plancher_issu_du_pack_se_lit_et_s_ecrit_a_l_identique() {
        ObjectNode json = autoParticulierWithPricing();
        pricingStep(json, 0, 3).remove("minimum");
        pricingStep(json, 0, 3).put("source", "JURISDICTION_PACK");

        PricingStep floor = DefinitionReader.read(json).pricing().coverages().getFirst().steps().get(3);

        assertThat(floor.type()).isEqualTo(StepType.FLOOR);
        assertThat(floor.source()).isEqualTo(PricingStep.JURISDICTION_PACK);
        assertThat(floor.minimum()).isNull();
        assertThat(DefinitionReader.write(DefinitionReader.read(json))).isEqualTo(json);
    }

    @Test
    void une_source_de_plancher_inconnue_est_signalee() {
        ObjectNode json = autoParticulierWithPricing();
        pricingStep(json, 0, 0).put("source", "PACK");

        assertThat(invalid(json).violations())
                .extracting(FieldViolation::pointer, FieldViolation::code)
                .containsExactly(tuple("/pricing/coverages/0/steps/0/source", "UNKNOWN_VALUE"));
    }

    @Test
    void la_prime_ttc_attendue_se_lit_et_s_ecrit_a_l_identique() {
        ObjectNode json = autoParticulierWithPricing();
        pricingTestExpected(json, 0).put("invoiceTotal", "157000");

        PricingModel pricing = DefinitionReader.read(json).pricing();

        assertThat(pricing.tests().getFirst().expectedInvoiceTotal()).isEqualByComparingTo("157000");
        assertThat(pricing.tests().get(1).expectedInvoiceTotal()).isNull();
        assertThat(DefinitionReader.write(DefinitionReader.read(json))).isEqualTo(json);
    }

    @Test
    void une_prime_ttc_attendue_illisible_est_refusee() {
        ObjectNode json = autoParticulierWithPricing();
        pricingTestExpected(json, 0).put("invoiceTotal", "157 000");

        assertThat(invalid(json).violations())
                .extracting(FieldViolation::pointer, FieldViolation::code)
                .containsExactly(tuple("/pricing/tests/0/expected/invoiceTotal", "INVALID_FORMAT"));
    }

    static ObjectNode pricingTestExpected(ObjectNode json, int index) {
        return (ObjectNode) json.get("pricing").get("tests").get(index).get("expected");
    }
}
