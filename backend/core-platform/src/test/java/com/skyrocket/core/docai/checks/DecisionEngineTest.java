package com.skyrocket.core.docai.checks;

import static org.assertj.core.api.Assertions.assertThat;

import com.skyrocket.core.docai.DocumentType;
import com.skyrocket.core.docai.PieceStatus;
import com.skyrocket.core.docai.policy.DocumentRule;
import com.skyrocket.kernel.error.LocalizedMessage;
import java.util.List;
import org.junit.jupiter.api.Test;

class DecisionEngineTest {

    private static final DocumentRule REGISTRATION = PieceChecksTest.rule(DocumentType.VEHICLE_REGISTRATION);

    private static CheckResult passed(CheckCode code) {
        return new CheckResult(code, CheckResult.Outcome.PASSED, null);
    }

    private static CheckResult failed(CheckCode code, String text) {
        return new CheckResult(code, CheckResult.Outcome.FAILED, LocalizedMessage.of(text, text));
    }

    @Test
    void un_echec_bloquant_rejette_avec_sa_consigne() {
        Decision decision = DecisionEngine.decide(REGISTRATION,
                List.of(passed(CheckCode.READABLE), failed(CheckCode.PLATE, "plaque")));

        assertThat(decision.status()).isEqualTo(PieceStatus.REJECTED);
        assertThat(decision.instruction().fr()).isEqualTo("plaque");
    }

    @Test
    void un_echec_de_revue_met_a_verifier() {
        Decision decision = DecisionEngine.decide(REGISTRATION,
                List.of(passed(CheckCode.PLATE), failed(CheckCode.OWNER, "propriétaire")));

        assertThat(decision.status()).isEqualTo(PieceStatus.TO_REVIEW);
        assertThat(decision.instruction().fr()).isEqualTo("propriétaire");
    }

    @Test
    void une_incertitude_met_a_verifier() {
        Decision decision = DecisionEngine.decide(REGISTRATION, List.of(passed(CheckCode.PLATE),
                new CheckResult(CheckCode.CONFIDENCE, CheckResult.Outcome.UNCERTAIN, LocalizedMessage.same("doute"))));

        assertThat(decision.status()).isEqualTo(PieceStatus.TO_REVIEW);
        assertThat(decision.instruction().fr()).isEqualTo("doute");
    }

    @Test
    void tout_passe_valide_sans_consigne() {
        Decision decision = DecisionEngine.decide(REGISTRATION, List.of(passed(CheckCode.READABLE),
                passed(CheckCode.PLATE)));

        assertThat(decision.status()).isEqualTo(PieceStatus.VALIDATED);
        assertThat(decision.instruction()).isNull();
    }

    @Test
    void l_echec_bloquant_l_emporte_sur_la_revue() {
        Decision decision = DecisionEngine.decide(REGISTRATION,
                List.of(failed(CheckCode.OWNER, "propriétaire"), failed(CheckCode.PLATE, "plaque")));

        assertThat(decision.status()).isEqualTo(PieceStatus.REJECTED);
        assertThat(decision.instruction().fr()).isEqualTo("plaque");
    }

    @Test
    void sans_consentement_la_piece_est_a_verifier() {
        Decision decision = DecisionEngine.decide(REGISTRATION, List.of(
                new CheckResult(CheckCode.CONSENT, CheckResult.Outcome.FAILED, Instructions.consent())));

        assertThat(decision.status()).isEqualTo(PieceStatus.TO_REVIEW);
        assertThat(decision.instruction().fr()).contains("n'a pas consenti");
    }
}
