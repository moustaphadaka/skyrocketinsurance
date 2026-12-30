package com.skyrocket.core.policy;

import com.skyrocket.core.billing.InvoiceReminder;
import java.time.LocalDate;
import java.util.List;

/**
 * Suivi d'une échéance (§5.8, §5.11) : relances envoyées, procédure de non-paiement ({@code null} sans procédure) et
 * dates prévues tant que la procédure est ouverte — la suspension après la mise en demeure, la résiliation après la
 * suspension ({@code null} sinon, ou sans procédure dans le pack).
 */
public record InvoiceFollowUp(List<InvoiceReminder> reminders, Dunning dunning, LocalDate suspensionOn,
        LocalDate cancellationOn) {

    /** Étape de la procédure, lue sur ses dates. */
    public enum Stage {
        FORMAL_NOTICE,
        SUSPENDED,
        CANCELLED,
        CLOSED
    }

    static final InvoiceFollowUp NONE = new InvoiceFollowUp(List.of(), null, null, null);

    public InvoiceFollowUp {
        reminders = List.copyOf(reminders);
    }

    /** Suivi de l'échéance, avec les dates prévues de la procédure {@code procedure} si elle est ouverte. */
    static InvoiceFollowUp of(List<InvoiceReminder> reminders, Dunning dunning, DunningSteps.Procedure procedure) {
        if (dunning == null || !dunning.open() || procedure == null) {
            return new InvoiceFollowUp(reminders, dunning, null, null);
        }
        return dunning.suspendedOn() == null
                ? new InvoiceFollowUp(reminders, dunning, DunningSteps.suspensionOn(dunning.noticeOn(), procedure), null)
                : new InvoiceFollowUp(reminders, dunning, null,
                        DunningSteps.cancellationOn(dunning.suspendedOn(), procedure));
    }

    /** Étape de la procédure ; {@code null} sans procédure. */
    public Stage stage() {
        if (dunning == null) {
            return null;
        }
        if (dunning.cancelledOn() != null) {
            return Stage.CANCELLED;
        }
        if (dunning.closedOn() != null) {
            return Stage.CLOSED;
        }
        return dunning.suspendedOn() == null ? Stage.FORMAL_NOTICE : Stage.SUSPENDED;
    }

    /** Date de suspension que voit le client tant que la procédure est ouverte : prévue, puis faite. */
    public LocalDate customerSuspensionOn() {
        if (dunning == null || !dunning.open()) {
            return null;
        }
        return dunning.suspendedOn() != null ? dunning.suspendedOn() : suspensionOn;
    }
}
