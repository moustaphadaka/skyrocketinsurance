package com.skyrocket.core.policy;

import java.time.LocalDate;

/**
 * Procédure de non-paiement du pack juridictionnel (art. 13 du Code CIMA, délais à valider par juridiction) : mise en
 * demeure {@code formalNoticeAfterDays} jours après l'échéance, suspension {@code suspensionAfterDays} jours après la
 * mise en demeure, résiliation {@code cancellationAfterDays} jours après la suspension. Chaque délai court depuis
 * l'étape réellement faite : une étape tardive décale les suivantes.
 */
public final class DunningSteps {

    /** Délais de la procédure, en jours. */
    public record Procedure(int formalNoticeAfterDays, int suspensionAfterDays, int cancellationAfterDays) {}

    /** Étapes faites : date de la mise en demeure et de la suspension, nulles tant qu'elles ne le sont pas. */
    public record State(LocalDate noticeOn, LocalDate suspendedOn) {

        public static final State NONE = new State(null, null);
    }

    private DunningSteps() {}

    /** Étape à faire aujourd'hui pour cette échéance impayée. */
    public static DunningStep next(LocalDate dueDate, Procedure procedure, State state, LocalDate today) {
        if (state.noticeOn() == null) {
            return today.isBefore(dueDate.plusDays(procedure.formalNoticeAfterDays())) ? DunningStep.NONE
                    : DunningStep.FORMAL_NOTICE;
        }
        if (state.suspendedOn() == null) {
            return today.isBefore(suspensionOn(state.noticeOn(), procedure)) ? DunningStep.NONE
                    : DunningStep.SUSPENSION;
        }
        return today.isBefore(cancellationOn(state.suspendedOn(), procedure)) ? DunningStep.NONE
                : DunningStep.CANCELLATION;
    }

    /** Date de la suspension prévue après une mise en demeure. */
    public static LocalDate suspensionOn(LocalDate noticeOn, Procedure procedure) {
        return noticeOn.plusDays(procedure.suspensionAfterDays());
    }

    /** Date de la résiliation prévue après une suspension. */
    public static LocalDate cancellationOn(LocalDate suspendedOn, Procedure procedure) {
        return suspendedOn.plusDays(procedure.cancellationAfterDays());
    }
}
