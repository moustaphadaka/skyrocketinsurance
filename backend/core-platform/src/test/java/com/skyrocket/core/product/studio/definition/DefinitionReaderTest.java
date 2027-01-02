package com.skyrocket.core.product.studio.definition;

import static com.skyrocket.core.product.studio.Fixtures.JSON;
import static com.skyrocket.core.product.studio.Fixtures.autoParticulier;
import static com.skyrocket.core.product.studio.Fixtures.autoParticulierWithPricing;
import static com.skyrocket.core.product.studio.Fixtures.pricingStep;
import static com.skyrocket.core.product.studio.Fixtures.pricingTable;
import static com.skyrocket.core.product.studio.Fixtures.coverage;
import static com.skyrocket.core.product.studio.Fixtures.question;
import static com.skyrocket.core.product.studio.Fixtures.withQuestionnaire;
import static com.skyrocket.core.product.studio.Fixtures.withCommissions;
import static com.skyrocket.core.product.studio.Fixtures.withRules;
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
    void les_regles_se_lisent_et_s_ecrivent() {
        ObjectNode json = withRules(autoParticulierWithPricing());

        ProductDefinition definition = DefinitionReader.read(json);

        assertThat(definition.pricing().rules())
                .extracting(PricingRule::code, PricingRule::effect, PricingRule::level)
                .containsExactly(
                        tuple("VALEUR_ELEVEE", RuleEffect.REFERRAL, 2),
                        tuple("PUISSANCE_HORS_CIBLE", RuleEffect.EXCLUSION, null),
                        tuple("SANS_ANTIVOL", RuleEffect.WARNING, null));
        assertThat(definition.pricing().rules().getFirst().condition()).isEqualTo("valeurVenale > 150000000.0");
        assertThat(definition.pricing().rules().getFirst().message().fr()).startsWith("Valeur vénale supérieure");
        assertThat(DefinitionReader.write(definition)).isEqualTo(json);
        assertThat(DefinitionReader.read(autoParticulierWithPricing()).pricing().rules()).isEmpty();
    }

    @Test
    void le_questionnaire_se_lit_et_s_ecrit() {
        ObjectNode json = withQuestionnaire(autoParticulierWithPricing());

        ProductDefinition definition = DefinitionReader.read(json);

        Questionnaire questionnaire = definition.questionnaire();
        assertThat(questionnaire.steps())
                .extracting(QuestionnaireStep::code, QuestionnaireStep::purpose)
                .containsExactly(
                        tuple("BESOIN", StepPurpose.NEED),
                        tuple("VEHICULE", StepPurpose.RISK),
                        tuple("CIRCULATION", StepPurpose.RISK));
        assertThat(questionnaire.questions()).hasSize(9);
        Question energie = questionnaire.questions().get(2);
        assertThat(energie.type()).isEqualTo(QuestionType.LIST);
        assertThat(energie.variable()).isEqualTo("energie");
        assertThat(energie.options())
                .extracting(QuestionOption::value, option -> option.label().fr())
                .containsExactly(tuple("ESSENCE", "Essence"), tuple("DIESEL", "Gazole"));
        Question marque = questionnaire.questions().get(5);
        assertThat(marque.required()).isTrue();
        assertThat(marque.contractual()).isTrue();
        assertThat(marque.maxLength()).isEqualTo(100);
        assertThat(marque.showIf()).singleElement().satisfies(condition -> {
            assertThat(condition.question()).isEqualTo("antivol");
            assertThat(condition.values()).singleElement().satisfies(value -> assertThat(value.booleanValue()).isTrue());
        });
        assertThat(questionnaire.questions().get(6).showIf().getFirst().minimum()).isEqualByComparingTo("50000000");
        assertThat(questionnaire.questions().get(4).help().en()).isEqualTo("Device approved by the insurer.");
        assertThat(questionnaire.displayOrder()).extracting(Question::code).containsExactly(
                "usage", "puissanceFiscale", "energie", "valeurVenale", "antivol", "antivolMarque", "dateAchat", "zone",
                "transportRemunere");
        assertThat(DefinitionReader.write(definition)).isEqualTo(json);
        assertThat(DefinitionReader.read(autoParticulierWithPricing()).questionnaire()).isNull();
    }

    @Test
    void lit_le_bareme_de_commission_d_une_garantie() {
        ObjectNode json = withCommissions(autoParticulier());

        ProductDefinition definition = DefinitionReader.read(json);

        assertThat(definition.coverages().getFirst().commissions()).containsExactly(
                new CommissionRate(CommissionChannel.GENERAL_AGENT, new BigDecimal("10")),
                new CommissionRate(CommissionChannel.BROKER, new BigDecimal("12")));
        assertThat(definition.coverages().get(4).commissions()).containsExactly(
                new CommissionRate(CommissionChannel.GENERAL_AGENT, new BigDecimal("15")),
                new CommissionRate(CommissionChannel.BROKER, new BigDecimal("18")));
        assertThat(DefinitionReader.write(definition)).isEqualTo(json);
    }

    @Test
    void une_garantie_sans_bareme_a_une_liste_vide() {
        ProductDefinition definition = DefinitionReader.read(autoParticulier());

        assertThat(definition.coverages()).allSatisfy(coverage -> assertThat(coverage.commissions()).isEmpty());
        assertThat(DefinitionReader.write(definition).get("coverages").get(0).has("commissions")).isFalse();
    }

    @Test
    void canal_inconnu_refuse() {
        ObjectNode json = withCommissions(autoParticulier());
        ((ObjectNode) coverage(json, 0).get("commissions").get(0)).put("channel", "BANCASSURANCE");

        BusinessException refused = invalid(json);

        assertThat(refused.violations()).extracting(FieldViolation::pointer)
                .containsExactly("/coverages/0/commissions/0/channel");
    }

    @Test
    void taux_non_decimal_refuse() {
        ObjectNode json = withCommissions(autoParticulier());
        ((ObjectNode) coverage(json, 0).get("commissions").get(0)).put("percent", 12);
        ((ObjectNode) coverage(json, 1).get("commissions").get(1)).remove("percent");
        ((ObjectNode) coverage(json, 2).get("commissions").get(0)).put("plafond", "20");

        BusinessException refused = invalid(json);

        assertThat(refused.violations()).extracting(FieldViolation::pointer).containsExactlyInAnyOrder(
                "/coverages/0/commissions/0/percent",
                "/coverages/1/commissions/1/percent",
                "/coverages/2/commissions/0/plafond");
    }

    @Test
    void un_questionnaire_mal_forme_est_refuse_sous_son_pointeur() {
        ObjectNode json = withQuestionnaire(autoParticulierWithPricing());
        ObjectNode questionnaire = (ObjectNode) json.get("questionnaire");
        ((ObjectNode) questionnaire.get("steps").get(0)).put("purpose", "CONSEIL");
        ((ObjectNode) questionnaire.get("steps").get(1)).put("code", "vehicule");
        question(json, 0).put("type", "PHOTO");
        question(json, 1).put("code", "Puissance");
        ((ObjectNode) question(json, 2).get("options").get(0)).remove("label");
        question(json, 3).put("required", "oui");
        question(json, 5).put("maxLength", 0);
        ((ObjectNode) question(json, 5).get("showIf").get(0)).put("question", 12);
        question(json, 6).put("couleur", "bleu");
        ((ObjectNode) question(json, 6).get("showIf").get(0)).put("minimum", "beaucoup");
        questionnaire.putArray("pages");

        BusinessException refused = invalid(json);

        assertThat(refused.violations()).extracting(FieldViolation::pointer).containsExactlyInAnyOrder(
                "/questionnaire/pages",
                "/questionnaire/steps/0/purpose",
                "/questionnaire/steps/1/code",
                "/questionnaire/questions/0/type",
                "/questionnaire/questions/1/code",
                "/questionnaire/questions/2/options/0/label",
                "/questionnaire/questions/3/required",
                "/questionnaire/questions/5/maxLength",
                "/questionnaire/questions/5/showIf/0/question",
                "/questionnaire/questions/6/couleur",
                "/questionnaire/questions/6/showIf/0/minimum");
    }

    @Test
    void une_regle_mal_formee_est_refusee_sous_son_pointeur() {
        ObjectNode json = withRules(autoParticulierWithPricing());
        ArrayNode rules = (ArrayNode) json.get("pricing").get("rules");
        ((ObjectNode) rules.get(0)).put("code", "valeur");
        ((ObjectNode) rules.get(1)).put("effect", "REFUS");
        ((ObjectNode) rules.get(2)).remove("condition");
        ((ObjectNode) rules.get(2)).remove("message");

        BusinessException refused = invalid(json);

        assertThat(refused.violations()).extracting(FieldViolation::pointer).contains(
                "/pricing/rules/0/code", "/pricing/rules/1/effect", "/pricing/rules/2/condition",
                "/pricing/rules/2/message");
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
                .containsExactly(
                        StepType.TABLE, StepType.FORMULA, StepType.COEFFICIENTS, StepType.FLOOR, StepType.FLOOR);
        assertThat(rc.steps().get(4).source()).isEqualTo(PricingStep.JURISDICTION_PACK);
        assertThat(rc.steps().get(2).factors())
                .containsExactly(new Factor("ZONE_CONAKRY", "zone == 'CONAKRY'", new BigDecimal("1.2")));
        assertThat(rc.steps().get(3).minimum()).isEqualByComparingTo("50000");
        assertThat(pricing.tests().getFirst().expectedInvoiceTotal()).isEqualByComparingTo("157000");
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

    /** Modèle tarifaire avec remise, court terme et fractionnement (variables, étapes et réglages ajoutés). */
    static ObjectNode withTermAndInstalments() {
        ObjectNode json = autoParticulierWithPricing();
        ObjectNode pricing = (ObjectNode) json.get("pricing");
        ArrayNode variables = (ArrayNode) pricing.get("variables");
        ObjectNode remise = variables.addObject().put("code", "remise").put("type", "NUMBER");
        remise.putObject("label").put("fr", "Remise commerciale (%)");
        remise.put("minimum", "-20").put("maximum", "0");
        ObjectNode duree = variables.addObject().put("code", "dureeMois").put("type", "NUMBER");
        duree.putObject("label").put("fr", "Durée (mois)");
        duree.put("minimum", "1").put("maximum", "12");
        ObjectNode fractionnement = variables.addObject().put("code", "fractionnement").put("type", "TEXT");
        fractionnement.putObject("label").put("fr", "Fractionnement");
        fractionnement.putArray("values").add("ANNUEL").add("SEMESTRIEL");
        ArrayNode steps = (ArrayNode) pricing.get("coverages").get(0).get("steps");
        steps.insertObject(3).put("type", "ADJUSTMENT").put("variable", "remise");
        steps.addObject().put("type", "DURATION").put("table", "COURT_TERME");
        steps.addObject().put("type", "DURATION");
        pricing.putObject("term").put("variable", "dureeMois");
        ObjectNode instalments = pricing.putObject("instalments").put("variable", "fractionnement");
        ArrayNode options = instalments.putArray("options");
        options.addObject().put("value", "ANNUEL").put("months", 12).put("loading", "0");
        options.addObject().put("value", "SEMESTRIEL").put("months", 6).put("loading", "3.5");
        return json;
    }

    static ObjectNode instalmentOption(ObjectNode json, int index) {
        return (ObjectNode) json.get("pricing").get("instalments").get("options").get(index);
    }

    @Test
    void lit_et_ecrit_duree_et_fractionnement() {
        ObjectNode json = withTermAndInstalments();

        PricingModel pricing = DefinitionReader.read(json).pricing();

        assertThat(pricing.term()).isEqualTo(new PricingTerm("dureeMois"));
        assertThat(pricing.instalments().variable()).isEqualTo("fractionnement");
        assertThat(pricing.instalments().options())
                .containsExactly(
                        new InstalmentPlan.Option("ANNUEL", 12, new BigDecimal("0")),
                        new InstalmentPlan.Option("SEMESTRIEL", 6, new BigDecimal("3.5")));
        List<PricingStep> steps = pricing.coverages().getFirst().steps();
        assertThat(steps.get(3).type()).isEqualTo(StepType.ADJUSTMENT);
        assertThat(steps.get(3).variable()).isEqualTo("remise");
        assertThat(steps.get(6).type()).isEqualTo(StepType.DURATION);
        assertThat(steps.get(6).table()).isEqualTo("COURT_TERME");
        assertThat(steps.get(7).table()).isNull();

        assertThat(DefinitionReader.write(DefinitionReader.read(json))).isEqualTo(json);
    }

    @Test
    void sans_duree_ni_fractionnement_le_modele_n_en_porte_pas() {
        PricingModel pricing = DefinitionReader.read(autoParticulierWithPricing()).pricing();

        assertThat(pricing.term()).isNull();
        assertThat(pricing.instalments()).isNull();
        assertThat(DefinitionReader.write(DefinitionReader.read(autoParticulierWithPricing())).get("pricing").has("term"))
                .isFalse();
    }

    @Test
    void refuse_une_etape_INSTALMENT() {
        ObjectNode json = autoParticulierWithPricing();
        pricingStep(json, 0, 0).put("type", "INSTALMENT");

        BusinessException error = invalid(json);

        assertThat(error.violations())
                .extracting(FieldViolation::pointer, FieldViolation::code)
                .containsExactly(tuple("/pricing/coverages/0/steps/0/type", "INVALID_VALUE"));
        assertThat(error.violations().getFirst().message().in("fr")).contains("fractionnement");
    }

    @Test
    void refuse_une_periode_hors_liste() {
        ObjectNode json = withTermAndInstalments();
        instalmentOption(json, 1).put("months", 5);

        BusinessException error = invalid(json);

        assertThat(error.violations())
                .extracting(FieldViolation::pointer, FieldViolation::code)
                .containsExactly(tuple("/pricing/instalments/options/1/months", "INVALID_VALUE"));
        assertThat(error.violations().getFirst().message().in("en")).contains("1, 2, 3, 4, 6, 12");
    }

    @Test
    void refuse_une_periode_qui_n_est_pas_un_entier() {
        ObjectNode json = withTermAndInstalments();
        instalmentOption(json, 1).put("months", "6");

        assertThat(invalid(json).violations())
                .extracting(FieldViolation::pointer, FieldViolation::code)
                .containsExactly(tuple("/pricing/instalments/options/1/months", "INVALID_TYPE"));
    }

    @Test
    void refuse_une_majoration_hors_bornes() {
        ObjectNode json = withTermAndInstalments();
        instalmentOption(json, 0).put("loading", "-1");
        instalmentOption(json, 1).put("loading", "100.5");

        assertThat(invalid(json).violations())
                .extracting(FieldViolation::pointer, FieldViolation::code)
                .containsExactly(
                        tuple("/pricing/instalments/options/0/loading", "OUT_OF_RANGE"),
                        tuple("/pricing/instalments/options/1/loading", "OUT_OF_RANGE"));
    }

    @Test
    void refuse_un_fractionnement_sans_option_ou_avec_trop_d_options() {
        ObjectNode empty = withTermAndInstalments();
        ((ObjectNode) empty.get("pricing").get("instalments")).putArray("options");
        ObjectNode tooMany = withTermAndInstalments();
        ArrayNode options = (ArrayNode) tooMany.get("pricing").get("instalments").get("options");
        for (int i = 0; i < 5; i++) {
            options.addObject().put("value", "V" + i).put("months", 12).put("loading", "0");
        }

        assertThat(invalid(empty).violations())
                .extracting(FieldViolation::pointer, FieldViolation::code)
                .containsExactly(tuple("/pricing/instalments/options", "REQUIRED"));
        assertThat(invalid(tooMany).violations())
                .extracting(FieldViolation::pointer, FieldViolation::code)
                .containsExactly(tuple("/pricing/instalments/options", "TOO_MANY"));
    }

    @Test
    void refuse_les_champs_inconnus_de_la_duree_et_du_fractionnement() {
        ObjectNode json = withTermAndInstalments();
        ((ObjectNode) json.get("pricing").get("term")).put("unit", "MONTH");
        instalmentOption(json, 0).put("count", 1);
        ((ObjectNode) json.get("pricing").get("instalments")).remove("variable");

        assertThat(invalid(json).violations())
                .extracting(FieldViolation::pointer, FieldViolation::code)
                .containsExactlyInAnyOrder(
                        tuple("/pricing/term/unit", "UNKNOWN_FIELD"),
                        tuple("/pricing/instalments/variable", "REQUIRED"),
                        tuple("/pricing/instalments/options/0/count", "UNKNOWN_FIELD"));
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
    void un_plancher_issu_du_pack_n_a_pas_de_minimum() {
        PricingStep floor = DefinitionReader.read(autoParticulierWithPricing()).pricing().coverages().getFirst()
                .steps().get(4);

        assertThat(floor.type()).isEqualTo(StepType.FLOOR);
        assertThat(floor.source()).isEqualTo(PricingStep.JURISDICTION_PACK);
        assertThat(floor.minimum()).isNull();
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
    void la_prime_ttc_attendue_est_facultative() {
        PricingModel pricing = DefinitionReader.read(autoParticulierWithPricing()).pricing();

        assertThat(pricing.tests().get(1).expectedInvoiceTotal()).isNull();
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
