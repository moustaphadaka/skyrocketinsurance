package com.skyrocket.core.product.studio.definition;

import static com.skyrocket.core.product.studio.Fixtures.JSON;
import static com.skyrocket.core.product.studio.Fixtures.autoParticulier;
import static com.skyrocket.core.product.studio.Fixtures.coverage;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;
import static org.assertj.core.api.Assertions.tuple;

import com.skyrocket.kernel.error.BusinessException;
import com.skyrocket.kernel.error.ErrorCode;
import com.skyrocket.kernel.error.FieldViolation;
import com.skyrocket.kernel.money.CurrencyCode;
import java.math.BigDecimal;
import org.junit.jupiter.api.Test;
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
}
