package com.skyrocket.core.policy;

import com.skyrocket.core.audit.AuditRecord;
import com.skyrocket.core.audit.AuditTrail;
import com.skyrocket.core.billing.Invoice;
import com.skyrocket.core.billing.InvoiceKind;
import com.skyrocket.core.billing.InvoicePaid;
import com.skyrocket.core.billing.InvoiceReminder;
import com.skyrocket.core.billing.InvoiceStatus;
import com.skyrocket.core.billing.Invoices;
import com.skyrocket.core.billing.ReminderSchedule;
import com.skyrocket.core.common.security.Actor;
import com.skyrocket.core.document.StoredDocument;
import com.skyrocket.core.messaging.MessageFormats;
import com.skyrocket.core.referential.JurisdictionPack;
import com.skyrocket.core.referential.JurisdictionPacks;
import com.skyrocket.core.task.OpenTask;
import com.skyrocket.core.task.TaskKind;
import com.skyrocket.core.task.Tasks;
import com.skyrocket.kernel.error.LocalizedMessage;
import java.time.LocalDate;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Créances des contrats (§5.8, §5.11) : avis d'échéance et relances des échéances émises et impayées, tâche d'appel de
 * l'agent au premier jour de retard, fermée au lettrage ; procédure de non-paiement du pack (mise en demeure,
 * suspension, résiliation), arrêtée par le paiement, qui remet en vigueur au lendemain un contrat qu'elle a suspendu.
 * Le tout sous l'acteur système {@code system:dunning}, dans le locataire courant.
 */
@Service
public class PolicyReceivables {

    static final Actor SYSTEM = new Actor("system:dunning", "system:dunning", Set.of(PolicyService.UNDERWRITER));
    static final String INVOICE = "INVOICE";
    static final String PAID = "PAID";

    private static final Logger LOG = LoggerFactory.getLogger(PolicyReceivables.class);

    private final Invoices invoices;
    private final PolicyActs acts;
    private final PolicyLedger ledger;
    private final Tasks tasks;
    private final ApplicationEventPublisher events;
    private final ReceivablesProperties properties;
    private final PolicyLifecycle lifecycle;
    private final DunningRepository dunnings;
    private final JurisdictionPacks packs;
    private final FormalNotices notices;
    private final AuditTrail audit;
    private final TransactionTemplate savepoint;

    PolicyReceivables(Invoices invoices, PolicyActs acts, PolicyLedger ledger, Tasks tasks,
            ApplicationEventPublisher events, ReceivablesProperties properties, PolicyLifecycle lifecycle,
            DunningRepository dunnings, JurisdictionPacks packs, FormalNotices notices, AuditTrail audit,
            PlatformTransactionManager transactionManager) {
        this.invoices = invoices;
        this.acts = acts;
        this.ledger = ledger;
        this.tasks = tasks;
        this.events = events;
        this.properties = properties;
        this.lifecycle = lifecycle;
        this.dunnings = dunnings;
        this.packs = packs;
        this.notices = notices;
        this.audit = audit;
        this.savepoint = new TransactionTemplate(transactionManager);
        this.savepoint.setPropagationBehavior(TransactionDefinition.PROPAGATION_NESTED);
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
        PolicyStatus status = statusOn(policy, today);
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

    /**
     * Étape de la procédure de non-paiement due au jour {@code today} pour l'échéance (§5.8, art. 13 du Code CIMA),
     * faite et rendue ; {@code NONE} si aucune ne l'est. Une seule procédure par contrat, sur l'échéance émise la plus
     * ancienne de ses termes acquis, tant qu'il n'est ni annulé, ni résilié, ni échu ; délais du pack du prix figé (aucune
     * procédure sans eux). La procédure ouverte est d'abord réglée : close au paiement de son échéance (et le contrat
     * remis en vigueur s'il le faut), close « contrat terminé » si l'échéance est annulée ou le contrat terminé.
     * <ul>
     *   <li>mise en demeure : document {@code FORMAL_NOTICE}, journal {@code policy.formal_notice}, client averti avec
     *       la date de suspension ;
     *   <li>suspension {@code UNPAID_PREMIUM} du jour, si le contrat est en vigueur ce jour-là (sinon elle attend) ;
     *       client averti avec la date de résiliation ;
     *   <li>résiliation {@code NON_PAYMENT} du jour, sans ristourne ; la tâche d'appel est fermée.
     * </ul>
     */
    @Transactional
    public DunningStep dun(UUID invoiceId, LocalDate today) {
        Invoice invoice = invoices.find(invoiceId);
        if (invoice.kind() != InvoiceKind.PREMIUM || !PolicyService.OBJECT_TYPE.equals(invoice.subjectType())) {
            return DunningStep.NONE;
        }
        Policy policy = acts.existing(invoice.subjectId());
        PolicyStatus status = statusOn(policy, today);
        Optional<Dunning> open = dunnings.openFor(policy.id());
        if (open.isPresent()) {
            Dunning current = open.get();
            Invoice dunned = current.invoiceId().equals(invoiceId) ? invoice : invoices.find(current.invoiceId());
            if (dunned.status() == InvoiceStatus.PAID) {
                paid(current, today);
                return DunningStep.NONE;
            }
            if (dunned.status() != InvoiceStatus.ISSUED || ended(status)) {
                end(current, today);
                return DunningStep.NONE;
            }
            if (!current.invoiceId().equals(invoiceId)) {
                return DunningStep.NONE;
            }
        } else if (invoice.status() != InvoiceStatus.ISSUED || ended(status)
                || dunnings.find(invoiceId).isPresent() || !invoiceId.equals(oldestUnpaid(policy))) {
            return DunningStep.NONE;
        }
        Optional<DunningSteps.Procedure> found = procedure(policy);
        if (found.isEmpty()) {
            return DunningStep.NONE;
        }
        DunningSteps.Procedure procedure = found.get();
        DunningStep step = DunningSteps.next(invoice.dueDate(), procedure,
                open.map(Dunning::state).orElse(DunningSteps.State.NONE), today);
        switch (step) {
            case FORMAL_NOTICE -> notice(policy, invoice, today, procedure);
            case SUSPENSION -> {
                if (status != PolicyStatus.IN_FORCE) {
                    return DunningStep.NONE;
                }
                lifecycle.suspendForNonPayment(policy.id(), today, invoice.number());
                dunnings.markSuspended(invoiceId, today, lastTransaction(policy));
                events.publishEvent(new PolicySuspendedForNonPayment(policy.id(), policy.partyId(), policy.number(),
                        invoice.number(), today, DunningSteps.cancellationOn(today, procedure)));
            }
            case CANCELLATION -> {
                lifecycle.cancelForNonPayment(policy.id(), today, invoice.number());
                dunnings.markCancelled(invoiceId, today, lastTransaction(policy));
                tasks.closeFor(INVOICE, invoiceId, Set.of(TaskKind.PREMIUM_FOLLOW_UP), Dunning.POLICY_ENDED, SYSTEM);
            }
            case NONE -> {
            }
        }
        return step;
    }

    /**
     * Paiement de l'échéance le {@code paidOn} : sa procédure ouverte est close ({@code PAID}) ; si elle a suspendu le
     * contrat, celui-ci est remis en vigueur au lendemain (du paiement, ou de la suspension si elle est postérieure),
     * sans report du terme, s'il est encore suspendu ce jour-là et que ce jour est dans le terme.
     */
    @Transactional
    public void onPaid(UUID invoiceId, LocalDate paidOn) {
        dunnings.find(invoiceId).filter(Dunning::open).ifPresent(open -> paid(open, paidOn));
    }

    /**
     * Le lettrage d'une échéance ferme sa tâche d'appel et arrête sa procédure de non-paiement, dans la transaction du
     * lettrage ; la remise en vigueur se fait sous un point de reprise : un échec ne fait pas échouer le paiement, et la
     * passe quotidienne la reprend (procédure restée ouverte sur une échéance payée).
     */
    @EventListener
    void on(InvoicePaid paid) {
        tasks.closeFor(INVOICE, paid.invoiceId(), Set.of(TaskKind.PREMIUM_FOLLOW_UP), PAID, SYSTEM);
        LocalDate today = acts.today();
        try {
            savepoint.executeWithoutResult(status -> dunnings.find(paid.invoiceId()).filter(Dunning::open)
                    .ifPresent(open -> paid(open, today)));
        } catch (RuntimeException failure) {
            LOG.warn("Procédure de non-paiement de la quittance {} non close au paiement : {}", paid.number(),
                    failure.toString());
        }
    }

    private void paid(Dunning open, LocalDate paidOn) {
        dunnings.close(open.invoiceId(), paidOn, Dunning.PAID);
        if (open.suspendedOn() == null || open.cancelledOn() != null) {
            return;
        }
        Policy policy = acts.existing(open.policyId());
        LocalDate effect = (paidOn.isAfter(open.suspendedOn()) ? paidOn : open.suspendedOn()).plusDays(1);
        if (effect.isAfter(policy.endsOn()) || statusOn(policy, effect) != PolicyStatus.SUSPENDED) {
            return;
        }
        lifecycle.reinstateAfterPayment(policy.id(), effect, invoices.find(open.invoiceId()).number());
    }

    private void end(Dunning open, LocalDate today) {
        dunnings.close(open.invoiceId(), today, Dunning.POLICY_ENDED);
        tasks.closeFor(INVOICE, open.invoiceId(), Set.of(TaskKind.PREMIUM_FOLLOW_UP), Dunning.POLICY_ENDED, SYSTEM);
    }

    private void notice(Policy policy, Invoice invoice, LocalDate today, DunningSteps.Procedure procedure) {
        StoredDocument document = notices.issue(policy, invoice, today, procedure, acts.now());
        dunnings.insertNotice(invoice.id(), policy.id(), today, document.id());
        LocalDate suspensionOn = DunningSteps.suspensionOn(today, procedure);
        Map<String, Object> details = new LinkedHashMap<>();
        details.put("invoice", invoice.number());
        details.put("dueDate", invoice.dueDate().toString());
        details.put("noticeOn", today.toString());
        details.put("suspensionOn", suspensionOn.toString());
        details.put("document", document.id().toString());
        audit.record(new AuditRecord("policy.formal_notice", PolicyService.OBJECT_TYPE, policy.id(), policy.number(),
                SYSTEM, details));
        events.publishEvent(new FormalNoticeIssued(policy.id(), policy.partyId(), policy.number(), invoice.number(),
                invoice.instalment(), invoice.instalments(), invoice.dueDate(), invoice.total(), invoice.currency(),
                today, suspensionOn));
    }

    /** Échéance de prime émise la plus ancienne des termes acquis du contrat, nulle s'il n'y en a pas. */
    private UUID oldestUnpaid(Policy policy) {
        return invoices.forSubject(PolicyService.OBJECT_TYPE, policy.id()).stream()
                .filter(candidate -> candidate.kind() == InvoiceKind.PREMIUM
                        && candidate.status() == InvoiceStatus.ISSUED
                        && (candidate.term() == null || candidate.term() <= policy.term()))
                .min(Comparator.comparing(Invoice::dueDate))
                .map(Invoice::id)
                .orElse(null);
    }

    /** Délais de la procédure du pack du prix figé du contrat, s'il en porte une. */
    private Optional<DunningSteps.Procedure> procedure(Policy policy) {
        var pack = policy.price().pack();
        if (pack == null) {
            return Optional.empty();
        }
        return packs.find(pack.jurisdiction(), pack.version())
                .flatMap(JurisdictionPack::nonPaymentProcedure)
                .map(rules -> new DunningSteps.Procedure(rules.formalNoticeAfterDays(), rules.suspensionAfterDays(),
                        rules.cancellationAfterDays()));
    }

    private UUID lastTransaction(Policy policy) {
        return ledger.transactions(policy.id()).getLast().id();
    }

    private PolicyStatus statusOn(Policy policy, LocalDate on) {
        return PolicyTimeline.statusOn(ledger.currentSegments(policy.id()), on, policy.endsOn());
    }

    private static boolean ended(PolicyStatus status) {
        return status == PolicyStatus.VOID || status == PolicyStatus.CANCELLED || status == PolicyStatus.EXPIRED;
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
