package com.skyrocket.core.product;

import static org.assertj.core.api.Assertions.assertThat;

import com.skyrocket.core.product.Offer.OfferCondition;
import com.skyrocket.core.product.Offer.OfferOption;
import com.skyrocket.core.product.Offer.OfferQuestion;
import com.skyrocket.core.product.Offer.OfferQuestionnaire;
import com.skyrocket.core.product.Offer.OfferStep;
import com.skyrocket.kernel.error.FieldViolation;
import java.math.BigDecimal;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.JsonNodeFactory;

class QuestionnaireAnswersTest {

    static final JsonNodeFactory NODES = JsonNodeFactory.instance;

    static OfferQuestion question(String code, String type, List<OfferCondition> showIf) {
        return new OfferQuestion(code, "VEHICULE", type, new LocalizedText(code, code), null, true, true, null,
                List.of(), null, null, null, showIf);
    }

    static OfferCondition when(String question, JsonNode... values) {
        return new OfferCondition(question, List.of(values), null, null);
    }

    /** Antivol (oui ou non), sa marque si oui, la valeur vénale, la date d'achat au-delà de 50 000 000, le code de l'antivol si sa marque est « X ». */
    static OfferQuestionnaire questionnaire() {
        return new OfferQuestionnaire(
                List.of(new OfferStep("VEHICULE", new LocalizedText("Le véhicule", "The vehicle"), "RISK")),
                List.of(
                        question("antivol", "BOOLEAN", List.of()),
                        question("antivolMarque", "TEXT", List.of(when("antivol", NODES.booleanNode(true)))),
                        question("valeurVenale", "AMOUNT", List.of()),
                        question("dateAchat", "DATE", List.of(
                                new OfferCondition("valeurVenale", null, new BigDecimal("50000000"), null))),
                        question("antivolCode", "TEXT", List.of(when("antivolMarque", NODES.stringNode("X"))))));
    }

    static List<String> visible(Map<String, JsonNode> answers) {
        return QuestionnaireAnswers.visible(questionnaire(), answers).stream().map(OfferQuestion::code).toList();
    }

    @Test
    void une_question_conditionnelle_n_est_posee_que_si_sa_condition_tient() {
        assertThat(visible(Map.of("antivol", NODES.booleanNode(true), "valeurVenale", NODES.numberNode(60000000))))
                .containsExactly("antivol", "antivolMarque", "valeurVenale", "dateAchat");
        assertThat(visible(Map.of("antivol", NODES.booleanNode(false), "valeurVenale", NODES.numberNode(50000000))))
                .containsExactly("antivol", "valeurVenale", "dateAchat");
        assertThat(visible(Map.of("antivol", NODES.booleanNode(false), "valeurVenale", NODES.numberNode(1000))))
                .containsExactly("antivol", "valeurVenale");
    }

    @Test
    void une_condition_sur_une_question_masquee_est_fausse() {
        Map<String, JsonNode> answers = new HashMap<>();
        answers.put("antivol", NODES.booleanNode(false));
        answers.put("antivolMarque", NODES.stringNode("X"));

        assertThat(visible(answers)).containsExactly("antivol", "valeurVenale");
        assertThat(visible(Map.of())).containsExactly("antivol", "valeurVenale");
        answers.put("antivol", NODES.booleanNode(true));
        assertThat(visible(answers)).containsExactly("antivol", "antivolMarque", "valeurVenale", "antivolCode");
    }

    @Test
    void une_reponse_est_controlee_selon_son_type() {
        OfferQuestion puissance = new OfferQuestion("puissance", "VEHICULE", "NUMBER", new LocalizedText("P", "P"),
                null, true, true, "puissance", List.of(), BigDecimal.ONE, new BigDecimal("50"), null, List.of());
        OfferQuestion energie = new OfferQuestion("energie", "VEHICULE", "LIST", new LocalizedText("E", "E"), null,
                true, true, null, List.of(new OfferOption("ESSENCE", new LocalizedText("Essence", "Petrol"))), null,
                null, null, List.of());
        OfferQuestion marque = new OfferQuestion("marque", "VEHICULE", "TEXT", new LocalizedText("M", "M"), null,
                true, true, null, List.of(), null, null, 5, List.of());

        assertThat(code(puissance, NODES.stringNode("7"))).isEqualTo("INVALID_TYPE");
        assertThat(code(puissance, NODES.numberNode(60))).isEqualTo("OUT_OF_RANGE");
        assertThat(code(puissance, NODES.numberNode(0.5))).isEqualTo("OUT_OF_RANGE");
        assertThat(code(puissance, NODES.numberNode(7))).isNull();
        assertThat(code(energie, NODES.stringNode("TAXI"))).isEqualTo("INVALID_VALUE");
        assertThat(code(energie, NODES.stringNode("ESSENCE"))).isNull();
        assertThat(code(question("antivol", "BOOLEAN", List.of()), NODES.stringNode("oui"))).isEqualTo("INVALID_TYPE");
        assertThat(code(question("dateAchat", "DATE", List.of()), NODES.stringNode("2027-13-01")))
                .isEqualTo("INVALID_TYPE");
        assertThat(code(question("dateAchat", "DATE", List.of()), NODES.stringNode("2027-01-15"))).isNull();
        assertThat(code(marque, NODES.stringNode("Abcdef"))).isEqualTo("TOO_LONG");
        assertThat(code(question("libre", "TEXT", List.of()), NODES.stringNode("a".repeat(201)))).isEqualTo("TOO_LONG");
        assertThat(QuestionnaireAnswers.check(puissance, NODES.numberNode(60), "/answers/puissance"))
                .get().extracting(FieldViolation::pointer).isEqualTo("/answers/puissance");
    }

    static String code(OfferQuestion question, JsonNode answer) {
        return QuestionnaireAnswers.check(question, answer, "/answers/" + question.code())
                .map(FieldViolation::code)
                .orElse(null);
    }
}
