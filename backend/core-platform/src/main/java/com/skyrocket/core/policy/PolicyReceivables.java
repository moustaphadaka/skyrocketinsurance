package com.skyrocket.core.policy;

import com.skyrocket.core.billing.Invoice;
import com.skyrocket.core.billing.InvoiceKind;
import com.skyrocket.core.billing.InvoicePaid;
import com.skyrocket.core.billing.InvoiceReminder;
import com.skyrocket.core.billing.InvoiceStatus;
import com.skyrocket.core.billing.Invoices;
import com.skyrocket.core.billing.ReminderSchedule;
import com.skyrocket.core.common.security.Actor;
import com.skyrocket.core.messaging.MessageFormats;
import com.skyrocket.core.task.OpenTask;
import com.skyrocket.core.task.TaskKind;
import com.skyrocket.core.task.Tasks;
import com.skyrocket.kernel.error.LocalizedMessage;
import java.time.LocalDate;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Créances des contrats (§5.8, §5.11) : avis d'échéance et relances des échéances émises et impayées, tâche d'appel de
 * l'agent au premier jour de retard, fermée au lettrage. Le tout sous l'acteur système {@code system:dunning}, dans
 * le locataire courant.
 */
@Service
public class PolicyReceivables {

    static final Actor SYSTEM = new Actor("system:dunning", "system:dunning", Set.of(PolicyService.UNDERWRITER));
    static final String INVOICE = "INVOICE";
    static final String PAID = "PAID";

    private final Invoices invoices;
    private final PolicyActs acts;
    private final PolicyLedger ledger;
    private final Tasks tasks;
    private final ApplicationEventPublisher events;
    private final ReceivablesProperties properties;

    PolicyReceivables(Invoices invoices, PolicyActs acts, PolicyLedger ledger, Tasks tasks,
            ApplicationEventPublisher events, ReceivablesProperties properties) {
        this.invoices = invoices;
        this.acts = acts;
        this.ledger = ledger;
        this.tasks = tasks;
        this.events = events;
        this.properties = properties;
    }

    /**
     * Relance l'échéance au jour {@code today}, si une relance lui est due (§5.8) : l'échéance est une prime émise d'un
     * contrat ni annulé ni résilié à ce jour ; la relance est le plus grand décalage échu, pas encore fait et sans
     * décalage plus grand déjà fait ({@link ReminderSchedule#next}). Après l'échéance, seules les échéances d'un terme
     * acquis (pas celles d'une proposition de renouvellement) sont relancées, et jusqu'au terme du contrat. La relance
     * est enregistrée, le client averti ({@link PremiumReminderDue}) ; la première relance après l'échéance ouvre la
     * tâche d'appel {@code PREMIUM_FOLLOW_UP} des souscripteurs.
     *
     * @return le décalage relancé, vide si rien n'était dû
     */
    @Transactional
    public Optional<Integer> remind(UUID invoiceId, LocalDate today) {
        Invoice invoice = invoices.find(invoiceId);
        if (invoice.kind() != InvoiceKind.PREMIUM || invoice.status() != InvoiceStatus.ISSUED
                || !PolicyService.OBJECT_TYPE.equals(invoice.subjectType())) {
            return Optional.empty();
        }
        Policy policy = acts.existing(invoice.subjectId());
        PolicyStatus status = PolicyTimeline.statusOn(ledger.currentSegments(policy.id()), today, policy.endsOn());
        if (status == PolicyStatus.VOID || status == PolicyStatus.CANCELLED) {
            return Optional.empty();
        }
        Set<Integer> sent = invoices.reminders(invoiceId).stream().map(InvoiceReminder::offsetDays)
                .collect(Collectors.toSet());
        OptionalInt next = ReminderSchedule.next(invoice.dueDate(), today, properties.offsets(), sent);
        if (next.isEmpty()) {
            return Optional.empty();
        }
        int offset = next.getAsInt();
        boolean proposed = invoice.term() != null && invoice.term() > policy.term();
        if (offset > 0 && (proposed || today.isAfter(policy.endsOn()))) {
            return Optional.empty();
        }
        if (!invoices.recordReminder(invoiceId, offset, today)) {
            return Optional.empty();
        }
        events.publishEvent(new PremiumReminderDue(policy.id(), policy.partyId(), policy.number(), invoice.number(),
                invoice.instalment(), invoice.instalments(), invoice.dueDate(), invoice.total(), invoice.currency(),
                offset));
        if (Integer.valueOf(offset).equals(properties.firstOverdue())) {
            followUp(policy, invoice);
        }
        return Optional.of(offset);
    }

    /** Le lettrage d'une échéance ferme sa tâche d'appel, s'il y en a une ouverte. */
    @EventListener
    void on(InvoicePaid paid) {
        tasks.closeFor(INVOICE, paid.invoiceId(), Set.of(TaskKind.PREMIUM_FOLLOW_UP), PAID, SYSTEM);
    }

    private void followUp(Policy policy, Invoice invoice) {
        String instalment = instalment(invoice);
        String fr = "Prime à relancer : échéance " + instalment + " du contrat " + policy.number() + ", "
                + MessageFormats.amount(invoice.total(), "fr") + " " + invoice.currency() + ", à payer le "
                + MessageFormats.date(invoice.dueDate(), "fr") + " (quittance " + invoice.number() + ")";
        String en = "Premium to chase: instalment " + instalment + " of policy " + policy.number() + ", "
                + MessageFormats.amount(invoice.total(), "en") + " " + invoice.currency() + ", due on "
                + MessageFormats.date(invoice.dueDate(), "en") + " (invoice " + invoice.number() + ")";
        tasks.open(new OpenTask(TaskKind.PREMIUM_FOLLOW_UP, LocalizedMessage.of(fr, en), INVOICE, invoice.id(),
                invoice.number(), "/souscription/contrats/" + policy.id(), PolicyService.UNDERWRITER, null, Set.of(),
                Set.of(), null), SYSTEM);
    }

    /** Rang de l'échéance : « 2/4 », ou « 1/1 » pour une échéance unique. */
    static String instalment(Invoice invoice) {
        int rank = invoice.instalment() == null ? 1 : invoice.instalment();
        int count = invoice.instalments() == null ? 1 : invoice.instalments();
        return rank + "/" + count;
    }
}
