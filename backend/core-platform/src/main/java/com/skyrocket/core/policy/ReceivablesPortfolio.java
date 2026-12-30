package com.skyrocket.core.policy;

import com.skyrocket.core.billing.Invoice;
import com.skyrocket.core.billing.InvoiceReminder;
import com.skyrocket.core.billing.Invoices;
import com.skyrocket.core.common.security.Actor;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Lecture des impayés (§5.8, §5.11) : le portefeuille « Impayés » des souscripteurs et le suivi des échéances d'un
 * contrat (relances, procédure et dates prévues).
 */
@Service
class ReceivablesPortfolio {

    private final PolicyRepository policies;
    private final Invoices invoices;
    private final DunningRepository dunnings;
    private final DunningProcedures procedures;
    private final PolicyActs acts;

    ReceivablesPortfolio(PolicyRepository policies, Invoices invoices, DunningRepository dunnings,
            DunningProcedures procedures, PolicyActs acts) {
        this.policies = policies;
        this.invoices = invoices;
        this.dunnings = dunnings;
        this.procedures = procedures;
        this.acts = acts;
    }

    /**
     * Portefeuille « Impayés » au jour : échéances émises en retard des contrats en vigueur ou suspendus, hors
     * proposition de renouvellement, triées par retard décroissant puis montant décroissant, avec l'étape de la
     * procédure et la prochaine étape du pack. Souscripteur ou administrateur.
     */
    @Transactional(readOnly = true)
    public List<Receivable> portfolio(Actor actor, int limit, Receivable.Key after) {
        actor.requireAnyRole(PolicyLifecycle.MANAGERS);
        LocalDate today = acts.today();
        Map<String, Optional<DunningSteps.Procedure>> byPack = new HashMap<>();
        return policies.receivables(today, limit, after).stream()
                .map(row -> receivable(row, today, byPack.computeIfAbsent(row.jurisdiction() + "/" + row.packVersion(),
                        ignored -> procedures.of(row.jurisdiction(), row.packVersion()))))
                .toList();
    }

    /** Suivi des échéances {@code items} du contrat {@code policy}, par quittance (sans suivi : relances vides). */
    @Transactional(readOnly = true)
    public Map<UUID, InvoiceFollowUp> followUps(Policy policy, Collection<Invoice> items) {
        List<UUID> ids = items.stream().map(Invoice::id).toList();
        Map<UUID, List<InvoiceReminder>> reminders = invoices.remindersOf(ids);
        Map<UUID, Dunning> found = dunnings.forInvoices(ids);
        DunningSteps.Procedure procedure = found.isEmpty() ? null : procedures.of(policy).orElse(null);
        Map<UUID, InvoiceFollowUp> followUps = new LinkedHashMap<>();
        for (UUID id : ids) {
            followUps.put(id, InvoiceFollowUp.of(reminders.getOrDefault(id, List.of()), found.get(id), procedure));
        }
        return followUps;
    }

    private static Receivable receivable(PolicyRepository.ReceivableRow row, LocalDate today,
            Optional<DunningSteps.Procedure> procedure) {
        Receivable.Stage stage = row.suspendedOn() != null ? Receivable.Stage.SUSPENDED
                : row.noticeOn() != null ? Receivable.Stage.FORMAL_NOTICE : Receivable.Stage.OVERDUE;
        DunningStep next = null;
        LocalDate on = null;
        if (procedure.isPresent()) {
            DunningSteps.Procedure rules = procedure.get();
            switch (stage) {
                case OVERDUE -> {
                    if (!row.waiting()) {
                        next = DunningStep.FORMAL_NOTICE;
                        on = row.dueDate().plusDays(rules.formalNoticeAfterDays());
                    }
                }
                case FORMAL_NOTICE -> {
                    next = DunningStep.SUSPENSION;
                    on = DunningSteps.suspensionOn(row.noticeOn(), rules);
                }
                case SUSPENDED -> {
                    next = DunningStep.CANCELLATION;
                    on = DunningSteps.cancellationOn(row.suspendedOn(), rules);
                }
            }
        }
        return new Receivable(row.invoiceId(), row.invoiceNumber(), row.instalment(), row.instalments(),
                row.policyId(), row.policyNumber(), row.status(), row.partyId(), row.partyName(), row.dueDate(),
                (int) ChronoUnit.DAYS.between(row.dueDate(), today), row.total(), row.currency(), stage, next, on);
    }
}
