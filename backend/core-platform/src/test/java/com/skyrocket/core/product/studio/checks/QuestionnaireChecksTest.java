package com.skyrocket.core.product.studio.checks;

import static com.skyrocket.core.product.studio.Fixtures.autoParticulierWithPricing;
import static com.skyrocket.core.product.studio.Fixtures.question;
import static com.skyrocket.core.product.studio.Fixtures.withQuestionnaire;
import static org.assertj.core.api.Assertions.assertThat;

import com.skyrocket.core.product.studio.definition.DefinitionReader;
import java.util.List;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

class QuestionnaireChecksTest {

    static List<Finding> check(ObjectNode json) {
        return QuestionnaireChecks.check(DefinitionReader.read(json));
    }

    static List<String> pointers(List<Finding> findings) {
        return findings.stream().map(Finding::pointer).toList();
    }

    static String message(List<Finding> findings, String pointer) {
        return findings.stream()
                .filter(finding -> finding.pointer().equals(pointer))
                .map(finding -> finding.message().in("fr"))
                .findFirst()
                .orElseThrow(() -> new AssertionError("aucun constat sous " + pointer + " : " + pointers(findings)));
    }

    static ArrayNode questions(ObjectNode json) {
        return (ArrayNode) json.get("questionnaire").get("questions");
    }

    @Test
    void sans_questionnaire_le_controle_passe() {
        assertThat(check(autoParticulierWithPricing())).isEmpty();
        assertThat(check(withQuestionnaire(autoParticulierWithPricing()))).isEmpty();
    }

    @Test
    void le_questionnaire_couvre_chaque_variable_tarifaire() {
        ObjectNode json = withQuestionnaire(autoParticulierWithPricing());
        questions(json).remove(7);
        question(json, 0).put("variable", "inconnue");
        question(json, 7).put("variable", "antivol");

        List<Finding> findings = check(json);

        assertThat(pointers(findings)).containsExactlyInAnyOrder(
                "/pricing/variables/2", "/questionnaire/questions/0/variable", "/questionnaire/questions/7/variable");
        assertThat(message(findings, "/pricing/variables/2")).contains("zone");
        assertThat(message(findings, "/questionnaire/questions/0/variable")).contains("inconnue");
        assertThat(message(findings, "/questionnaire/questions/7/variable")).contains("antivol");
    }

    @Test
    void une_question_liee_a_le_type_et_les_valeurs_de_sa_variable() {
        ObjectNode json = withQuestionnaire(autoParticulierWithPricing());
        question(json, 1).put("type", "TEXT");
        ((ArrayNode) question(json, 2).get("options")).remove(1);
        question(json, 3).put("minimum", "0");
        question(json, 6).put("variable", "valeurVenale");

        List<Finding> findings = check(json);

        assertThat(pointers(findings)).contains(
                "/questionnaire/questions/1/variable",
                "/questionnaire/questions/2/variable",
                "/questionnaire/questions/3/minimum",
                "/questionnaire/questions/6/variable");
        assertThat(message(findings, "/questionnaire/questions/2/variable")).contains("DIESEL");
    }

    @Test
    void une_question_liee_est_obligatoire_et_toujours_posee() {
        ObjectNode json = withQuestionnaire(autoParticulierWithPricing());
        question(json, 4).put("required", false);
        question(json, 2).putArray("showIf").addObject().put("question", "usage").putArray("values").add("PRIVE");

        assertThat(pointers(check(json))).containsExactlyInAnyOrder(
                "/questionnaire/questions/4/required", "/questionnaire/questions/2/showIf");
    }

    @Test
    void une_condition_porte_sur_une_question_posee_avant() {
        ObjectNode json = withQuestionnaire(autoParticulierWithPricing());
        ((ObjectNode) question(json, 5).get("showIf").get(0)).put("question", "transportRemunere");
        ((ObjectNode) question(json, 6).get("showIf").get(0)).put("question", "inconnue");

        List<Finding> findings = check(json);

        assertThat(pointers(findings)).containsExactlyInAnyOrder(
                "/questionnaire/questions/5/showIf/0/question", "/questionnaire/questions/6/showIf/0/question");
        assertThat(message(findings, "/questionnaire/questions/5/showIf/0/question")).contains("transportRemunere");
    }

    @Test
    void une_condition_a_des_valeurs_ou_des_bornes_selon_le_type() {
        ObjectNode json = withQuestionnaire(autoParticulierWithPricing());
        ((ObjectNode) question(json, 5).get("showIf").get(0)).putArray("values").removeAll().add("oui");
        ObjectNode achat = (ObjectNode) question(json, 6).get("showIf").get(0);
        achat.putArray("values").add("1");
        question(json, 8).putArray("showIf").addObject().put("question", "usage").putArray("values").add("TAXI");
        ((ArrayNode) question(json, 8).get("showIf")).addObject().put("question", "zone");
        ((ArrayNode) question(json, 8).get("showIf")).addObject().put("question", "usage").put("maximum", "3");

        assertThat(pointers(check(json))).containsExactlyInAnyOrder(
                "/questionnaire/questions/5/showIf/0",
                "/questionnaire/questions/6/showIf/0",
                "/questionnaire/questions/8/showIf/0",
                "/questionnaire/questions/8/showIf/1",
                "/questionnaire/questions/8/showIf/2");
    }

    @Test
    void les_etapes_et_les_questions_sont_coherentes() {
        ObjectNode json = withQuestionnaire(autoParticulierWithPricing());
        ArrayNode steps = (ArrayNode) json.get("questionnaire").get("steps");
        steps.addObject().put("code", "VEHICULE").put("purpose", "RISK").putObject("title").put("fr", "Bis").put("en", "Bis");
        steps.addObject().put("code", "VIDE").put("purpose", "SALE").putObject("title").put("fr", "Vide").put("en", "Empty");
        question(json, 8).put("code", "zone");
        question(json, 0).put("step", "AILLEURS");
        question(json, 0).remove("options");
        question(json, 4).putArray("options").addObject().put("value", "OUI").putObject("label").put("fr", "Oui");
        question(json, 1).put("maxLength", 10);
        question(json, 3).remove("variable");
        question(json, 3).put("minimum", "10").put("maximum", "5");

        List<Finding> findings = check(json);

        assertThat(pointers(findings)).contains(
                "/questionnaire/steps/3/code",
                "/questionnaire/steps/4",
                "/questionnaire/questions/8/code",
                "/questionnaire/questions/0/step",
                "/questionnaire/questions/0/options",
                "/questionnaire/questions/4/options",
                "/questionnaire/questions/1/maxLength",
                "/questionnaire/questions/3/minimum");
    }
}
