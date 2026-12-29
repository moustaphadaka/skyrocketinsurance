package com.skyrocket.core.policy;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

import com.skyrocket.core.product.LocalizedText;
import com.skyrocket.core.product.Offer;
import com.skyrocket.core.product.Offer.OfferCoverage;
import com.skyrocket.core.product.Offer.OfferOption;
import com.skyrocket.core.product.Offer.OfferPlan;
import com.skyrocket.core.product.Offer.OfferQuestion;
import com.skyrocket.core.product.Offer.OfferQuestionnaire;
import com.skyrocket.core.product.Offer.OfferStep;
import com.skyrocket.core.product.Offer.OfferVariable;
import com.skyrocket.kernel.error.BusinessException;
import com.skyrocket.kernel.error.ErrorCode;
import com.skyrocket.kernel.error.FieldViolation;
import java.math.BigDecimal;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.JsonNodeFactory;

class EndorsementChangesTest {

    private static final JsonNodeFactory JSON = JsonNodeFactory.instance;

    private static final Offer OFFER = new Offer("AUTO", new LocalizedText("Auto", "Car"), "1.0", "GN", "GNF",
            List.of(plan("TIERS", "VOL"), plan("TOUS_RISQUES", "ASSISTANCE")),
            List.of(variable("usage"), variable("remise")), null, null,
            new OfferQuestionnaire(List.of(new OfferStep("RISQUE", text("Risque"), "RISK")), List.of(
                    question("immatriculation", "TEXT", true, null),
                    question("usage", "LIST", true, "usage", "PRIVE", "TAXI"),
                    question("remise", "NUMBER", false, "remise"))),
            null);

    private static final Map<String, JsonNode> ANSWERS = answers("immatriculation", JSON.stringNode("RC-1234-A"),
            "usage", JSON.stringNode("PRIVE"), "remise", JSON.numberNode(0));
    private static final Map<String, JsonNode> INPUTS = answers("usage", JSON.stringNode("PRIVE"),
            "remise", JSON.numberNode(0));

    @Test
    void la_nouvelle_immatriculation_est_un_changement_sans_variable() {
        EndorsementChanges.Result result = EndorsementChanges.apply(OFFER, "TIERS", List.of(), INPUTS, ANSWERS, null,
                null, Map.of("immatriculation", JSON.stringNode("RC-9876-B")));

        assertThat(result.changes()).containsExactly(new EndorsementChanges.Change("immatriculation",
                JSON.stringNode("RC-1234-A"), JSON.stringNode("RC-9876-B")));
        assertThat(result.answers()).containsEntry("immatriculation", JSON.stringNode("RC-9876-B"));
        assertThat(result.inputs()).isEqualTo(INPUTS);
        assertThat(result.plan()).isEqualTo("TIERS");
    }

    @Test
    void changer_l_usage_change_la_variable() {
        EndorsementChanges.Result result = EndorsementChanges.apply(OFFER, "TIERS", List.of(), INPUTS, ANSWERS, null,
                null, Map.of("usage", JSON.stringNode("TAXI")));

        assertThat(result.inputs()).containsEntry("usage", JSON.stringNode("TAXI")).containsEntry("remise",
                JSON.numberNode(0));
        assertThat(result.changes()).extracting(EndorsementChanges.Change::question).containsExactly("usage");
    }

    @Test
    void la_remise_ne_change_pas_par_avenant() {
        BusinessException refused = refusal(() -> EndorsementChanges.apply(OFFER, "TIERS", List.of(), INPUTS, ANSWERS,
                null, null, Map.of("remise", JSON.numberNode(10))));

        assertThat(refused.code()).isEqualTo(ErrorCode.VALIDATION_FAILED);
        assertThat(refused.violations()).extracting(FieldViolation::pointer, FieldViolation::code)
                .containsExactly(org.assertj.core.groups.Tuple.tuple("/answers/remise", "NOT_ALLOWED"));
    }

    @Test
    void rien_ne_change_est_refuse() {
        BusinessException refused = refusal(() -> EndorsementChanges.apply(OFFER, "TIERS", List.of(), INPUTS, ANSWERS,
                "TIERS", List.of(), Map.of("usage", JSON.stringNode("PRIVE"))));

        assertThat(refused.violations()).extracting(FieldViolation::pointer, FieldViolation::code)
                .containsExactly(org.assertj.core.groups.Tuple.tuple("/answers", "NO_CHANGE"));
    }

    @Test
    void une_question_inconnue_est_refusee() {
        BusinessException refused = refusal(() -> EndorsementChanges.apply(OFFER, "TIERS", List.of(), INPUTS, ANSWERS,
                null, null, Map.of("couleur", JSON.stringNode("ROUGE"))));

        assertThat(refused.violations()).extracting(FieldViolation::pointer, FieldViolation::code)
                .containsExactly(org.assertj.core.groups.Tuple.tuple("/answers/couleur", "UNKNOWN_FIELD"));
    }

    @Test
    void une_option_inconnue_d_une_liste_est_refusee() {
        BusinessException refused = refusal(() -> EndorsementChanges.apply(OFFER, "TIERS", List.of(), INPUTS, ANSWERS,
                null, null, Map.of("usage", JSON.stringNode("AMBULANCE"))));

        assertThat(refused.violations()).extracting(FieldViolation::pointer).containsExactly("/answers/usage");
    }

    @Test
    void une_question_obligatoire_ne_se_vide_pas() {
        BusinessException refused = refusal(() -> EndorsementChanges.apply(OFFER, "TIERS", List.of(), INPUTS, ANSWERS,
                null, null, answers("usage", JSON.nullNode())));

        assertThat(refused.violations()).extracting(FieldViolation::pointer, FieldViolation::code)
                .containsExactly(org.assertj.core.groups.Tuple.tuple("/answers/usage", "REQUIRED"));
    }

    @Test
    void la_formule_et_les_garanties_changent() {
        EndorsementChanges.Result result = EndorsementChanges.apply(OFFER, "TIERS", List.of("VOL"), INPUTS, ANSWERS,
                "TOUS_RISQUES", List.of("ASSISTANCE"), Map.of());

        assertThat(result.plan()).isEqualTo("TOUS_RISQUES");
        assertThat(result.options()).containsExactly("ASSISTANCE");
        assertThat(result.changes()).isEmpty();
        assertThat(result.answers()).isEqualTo(ANSWERS);
    }

    @Test
    void une_formule_inconnue_est_refusee() {
        BusinessException refused = refusal(() -> EndorsementChanges.apply(OFFER, "TIERS", List.of(), INPUTS, ANSWERS,
                "PREMIUM", null, Map.of()));

        assertThat(refused.violations()).extracting(FieldViolation::pointer, FieldViolation::code)
                .containsExactly(org.assertj.core.groups.Tuple.tuple("/plan", "UNKNOWN_VALUE"));
    }

    @Test
    void une_garantie_que_la_formule_ne_propose_pas_est_refusee() {
        BusinessException refused = refusal(() -> EndorsementChanges.apply(OFFER, "TIERS", List.of(), INPUTS, ANSWERS,
                null, List.of("ASSISTANCE"), Map.of()));

        assertThat(refused.violations()).extracting(FieldViolation::pointer, FieldViolation::code)
                .containsExactly(org.assertj.core.groups.Tuple.tuple("/options/0", "UNKNOWN_VALUE"));
    }

    @Test
    void sans_questionnaire_les_changements_portent_sur_les_variables() {
        Offer plain = new Offer("AUTO", text("Auto"), "1.0", "GN", "GNF", List.of(plan("TIERS")),
                List.of(variable("usage")), null, null);

        EndorsementChanges.Result result = EndorsementChanges.apply(plain, "TIERS", List.of(),
                Map.of("usage", JSON.stringNode("PRIVE")), Map.of(), null, null,
                Map.of("usage", JSON.stringNode("TAXI")));

        assertThat(result.inputs()).containsEntry("usage", JSON.stringNode("TAXI"));
        assertThat(result.answers()).isEmpty();
        assertThat(result.changes()).extracting(EndorsementChanges.Change::question).containsExactly("usage");
    }

    private static BusinessException refusal(Runnable action) {
        Throwable thrown = catchThrowable(action::run);
        assertThat(thrown).isInstanceOf(BusinessException.class);
        return (BusinessException) thrown;
    }

    private static OfferPlan plan(String code, String... optional) {
        List<OfferCoverage> coverages = new java.util.ArrayList<>();
        coverages.add(new OfferCoverage("RC", text("Responsabilité civile"), true, true));
        for (String option : optional) {
            coverages.add(new OfferCoverage(option, text(option), false, false));
        }
        return new OfferPlan(code, text(code), coverages);
    }

    private static OfferVariable variable(String code) {
        return new OfferVariable(code, text(code), "TEXT", List.of(), null, null);
    }

    private static OfferQuestion question(String code, String type, boolean contractual, String variable,
            String... options) {
        return new OfferQuestion(code, "RISQUE", type, text(code), null, true, contractual, variable,
                java.util.Arrays.stream(options).map(value -> new OfferOption(value, text(value))).toList(),
                type.equals("NUMBER") ? BigDecimal.ZERO : null, type.equals("NUMBER") ? new BigDecimal("50") : null,
                null, List.of());
    }

    private static LocalizedText text(String value) {
        return new LocalizedText(value, value);
    }

    private static Map<String, JsonNode> answers(Object... pairs) {
        Map<String, JsonNode> answers = new LinkedHashMap<>();
        for (int i = 0; i < pairs.length; i += 2) {
            answers.put((String) pairs[i], (JsonNode) pairs[i + 1]);
        }
        return answers;
    }
}
