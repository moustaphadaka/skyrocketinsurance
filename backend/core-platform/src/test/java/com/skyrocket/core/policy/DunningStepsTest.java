package com.skyrocket.core.policy;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDate;
import org.junit.jupiter.api.Test;

/** Étapes de la procédure de non-paiement du pack : mise en demeure, suspension, résiliation. */
class DunningStepsTest {

    private static final LocalDate DUE = LocalDate.of(2027, 4, 15);
    private static final DunningSteps.Procedure PROCEDURE = new DunningSteps.Procedure(10, 30, 10);

    @Test
    void rien_avant_dix_jours() {
        assertThat(DunningSteps.next(DUE, PROCEDURE, DunningSteps.State.NONE, LocalDate.of(2027, 4, 24)))
                .isEqualTo(DunningStep.NONE);
    }

    @Test
    void mise_en_demeure_a_j_plus_dix() {
        assertThat(DunningSteps.next(DUE, PROCEDURE, DunningSteps.State.NONE, LocalDate.of(2027, 4, 25)))
                .isEqualTo(DunningStep.FORMAL_NOTICE);
        assertThat(DunningSteps.next(DUE, PROCEDURE, DunningSteps.State.NONE, LocalDate.of(2027, 6, 30)))
                .isEqualTo(DunningStep.FORMAL_NOTICE);
    }

    @Test
    void suspension_trente_jours_apres_la_mise_en_demeure() {
        DunningSteps.State noticed = new DunningSteps.State(LocalDate.of(2027, 4, 25), null);

        assertThat(DunningSteps.next(DUE, PROCEDURE, noticed, LocalDate.of(2027, 5, 24))).isEqualTo(DunningStep.NONE);
        assertThat(DunningSteps.next(DUE, PROCEDURE, noticed, LocalDate.of(2027, 5, 25)))
                .isEqualTo(DunningStep.SUSPENSION);
    }

    @Test
    void mise_en_demeure_tardive_decale_la_suspension() {
        DunningSteps.State noticed = new DunningSteps.State(LocalDate.of(2027, 5, 2), null);

        assertThat(DunningSteps.next(DUE, PROCEDURE, noticed, LocalDate.of(2027, 5, 25))).isEqualTo(DunningStep.NONE);
        assertThat(DunningSteps.next(DUE, PROCEDURE, noticed, LocalDate.of(2027, 6, 1)))
                .isEqualTo(DunningStep.SUSPENSION);
    }

    @Test
    void resiliation_dix_jours_apres_la_suspension() {
        DunningSteps.State suspended = new DunningSteps.State(LocalDate.of(2027, 4, 25), LocalDate.of(2027, 5, 25));

        assertThat(DunningSteps.next(DUE, PROCEDURE, suspended, LocalDate.of(2027, 6, 3)))
                .isEqualTo(DunningStep.NONE);
        assertThat(DunningSteps.next(DUE, PROCEDURE, suspended, LocalDate.of(2027, 6, 4)))
                .isEqualTo(DunningStep.CANCELLATION);
    }

    @Test
    void dates_prevues() {
        assertThat(DunningSteps.suspensionOn(LocalDate.of(2027, 4, 25), PROCEDURE)).isEqualTo(LocalDate.of(2027, 5, 25));
        assertThat(DunningSteps.cancellationOn(LocalDate.of(2027, 5, 25), PROCEDURE))
                .isEqualTo(LocalDate.of(2027, 6, 4));
    }
}
