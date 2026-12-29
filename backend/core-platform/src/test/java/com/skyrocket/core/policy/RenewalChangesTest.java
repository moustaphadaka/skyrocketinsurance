package com.skyrocket.core.policy;

import static com.skyrocket.core.policy.EndorsementChangesTest.answers;
import static com.skyrocket.core.policy.EndorsementChangesTest.plan;
import static com.skyrocket.core.policy.EndorsementChangesTest.question;
import static com.skyrocket.core.policy.EndorsementChangesTest.refusal;
import static com.skyrocket.core.policy.EndorsementChangesTest.text;
import static com.skyrocket.core.policy.EndorsementChangesTest.variable;
import static org.assertj.core.api.Assertions.assertThat;

import com.skyrocket.core.product.Offer;
import com.skyrocket.core.product.Offer.OfferQuestion;
import com.skyrocket.core.product.Offer.OfferQuestionnaire;
import com.skyrocket.core.product.Offer.OfferStep;
import com.skyrocket.kernel.error.BusinessException;
import com.skyrocket.kernel.error.FieldViolation;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.assertj.core.groups.Tuple;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.JsonNodeFactory;

class RenewalChangesTest {

    private static final JsonNodeFactory JSON = JsonNodeFactory.instance;

    private static final List<OfferQuestion> QUESTIONS = List.of(
            question("immatriculation", "TEXT", true, null),
            question("usage", "LIST", true, "usage", "PRIVE", "TAXI"),
            question("remise", "NUMBER", false, "remise"));

    private static final Offer OFFER = offer(QUESTIONS);

    private static final Map<String, JsonNode> ANSWERS = answers("immatriculation", JSON.stringNode("RC-1234-A"),
            "usage", JSON.stringNode("PRIVE"), "remise", JSON.numberNode(0));
    private static final Map<String, JsonNode> INPUTS = answers("usage", JSON.stringNode("PRIVE"),
            "remise", JSON.numberNode(0));

    @Test
    void la_remise_change_au_renouvellement() {
        RenewalChanges.Result result = RenewalChanges.apply(OFFER, INPUTS, ANSWERS,
                Map.of("remise", JSON.numberNode(10)));

        assertThat(result.answers()).containsEntry("remise", JSON.numberNode(10));
        assertThat(result.inputs()).containsEntry("remise", JSON.numberNode(10)).containsEntry("usage",
                JSON.stringNode("PRIVE"));
        assertThat(result.changes()).containsExactly(
                new EndorsementChanges.Change("remise", JSON.numberNode(0), JSON.numberNode(10)));
    }

    @Test
    void l_usage_ne_change_pas_au_renouvellement() {
        BusinessException refused = refusal(() -> RenewalChanges.apply(OFFER, INPUTS, ANSWERS,
                Map.of("usage", JSON.stringNode("TAXI"))));

        assertThat(refused.violations()).extracting(FieldViolation::pointer, FieldViolation::code)
                .containsExactly(Tuple.tuple("/answers/usage", "NOT_ALLOWED"));
    }

    @Test
    void une_question_nouvelle_sans_reponse_se_complete() {
        Offer next = offer(withQuestion(question("antivol", "LIST", true, null, "OUI", "NON")));

        RenewalChanges.Result result = RenewalChanges.apply(next, INPUTS, ANSWERS,
                Map.of("antivol", JSON.stringNode("OUI")));

        assertThat(result.answers()).containsEntry("antivol", JSON.stringNode("OUI"));
        assertThat(result.changes()).extracting(EndorsementChanges.Change::question).containsExactly("antivol");
    }

    @Test
    void une_question_obligatoire_nouvelle_est_exigee() {
        Offer next = offer(withQuestion(question("antivol", "LIST", true, null, "OUI", "NON")));

        BusinessException refused = refusal(() -> RenewalChanges.apply(next, INPUTS, ANSWERS, Map.of()));

        assertThat(refused.violations()).extracting(FieldViolation::pointer, FieldViolation::code)
                .containsExactly(Tuple.tuple("/answers/antivol", "REQUIRED"));
    }

    @Test
    void sans_changement_le_risque_est_repris() {
        RenewalChanges.Result result = RenewalChanges.apply(OFFER, INPUTS, ANSWERS, null);

        assertThat(result.answers()).isEqualTo(ANSWERS);
        assertThat(result.inputs()).isEqualTo(INPUTS);
        assertThat(result.changes()).isEmpty();
    }

    @Test
    void une_question_inconnue_est_refusee() {
        BusinessException refused = refusal(() -> RenewalChanges.apply(OFFER, INPUTS, ANSWERS,
                Map.of("couleur", JSON.stringNode("ROUGE"))));

        assertThat(refused.violations()).extracting(FieldViolation::pointer, FieldViolation::code)
                .containsExactly(Tuple.tuple("/answers/couleur", "UNKNOWN_FIELD"));
    }

    @Test
    void sans_questionnaire_les_variables_changent() {
        Offer plain = new Offer("AUTO", text("Auto"), "1.0", "GN", "GNF", List.of(plan("TIERS")),
                List.of(variable("usage"), variable("remise")), null, null);

        RenewalChanges.Result result = RenewalChanges.apply(plain, INPUTS, Map.of(),
                Map.of("remise", JSON.numberNode(5)));

        assertThat(result.inputs()).containsEntry("remise", JSON.numberNode(5)).containsEntry("usage",
                JSON.stringNode("PRIVE"));
        assertThat(result.answers()).isEmpty();
        assertThat(result.changes()).extracting(EndorsementChanges.Change::question).containsExactly("remise");
    }

    private static List<OfferQuestion> withQuestion(OfferQuestion added) {
        List<OfferQuestion> questions = new ArrayList<>(QUESTIONS);
        questions.add(added);
        return questions;
    }

    private static Offer offer(List<OfferQuestion> questions) {
        return new Offer("AUTO", text("Auto"), "1.0", "GN", "GNF", List.of(plan("TIERS", "VOL")),
                List.of(variable("usage"), variable("remise")), null, null,
                new OfferQuestionnaire(List.of(new OfferStep("RISQUE", text("Risque"), "RISK")), questions), null);
    }
}
