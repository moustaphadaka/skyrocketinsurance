package com.skyrocket.core.billing;

import com.skyrocket.core.audit.AuditRecord;
import com.skyrocket.core.audit.AuditTrail;
import com.skyrocket.core.billing.InvoiceSettlement.Lines;
import com.skyrocket.core.billing.InvoiceSettlement.Settlement;
import com.skyrocket.core.common.security.Actor;
import com.skyrocket.core.common.tenancy.TenantContext;
import com.skyrocket.core.product.SalePrice;
import com.skyrocket.core.product.SalePrice.SaleInstalment;
import com.skyrocket.core.product.SalePrice.SaleInvoice;
import com.skyrocket.core.product.SalePrice.SaleTax;
import com.skyrocket.core.task.OpenTask;
import com.skyrocket.core.task.TaskKind;
import com.skyrocket.core.task.Tasks;
import com.skyrocket.kernel.error.BusinessException;
import com.skyrocket.kernel.error.ErrorCode;
import com.skyrocket.kernel.error.FieldViolation;
import com.skyrocket.kernel.error.LocalizedMessage;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.LongConsumer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.event.EventListener;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Quittances (§5.8) d'un contrat : l'échéancier émis à l'émission (la première échéance payée et lettrée, les
 * suivantes émises), le lettrage d'une échéance sur son paiement confirmé, l'annulation des échéances et l'émission du
 * remboursement par une résiliation ou une annulation, puis l'enregistrement du remboursement effectué par
 * l'administrateur. Les montants viennent du prix figé, jamais d'une requête.
 */
@Service
public class Invoices {

    static final String OBJECT_TYPE = "INVOICE";
    private static final String TENANT_ADMIN = "TENANT_ADMIN";
    private static final Set<String> REFUND_METHODS = Set.of("BANK_TRANSFER", "CHEQUE", "ORANGE_MONEY");

    private static final Logger LOG = LoggerFactory.getLogger(Invoices.class);

    private final InvoiceRepository invoices;
    private final PaymentRequestRepository requests;
    private final PaymentWithdrawals withdrawals;
    private final AuditTrail audit;
    private final Tasks tasks;
    private final ApplicationEventPublisher events;
    private final Commissions commissions;

    Invoices(InvoiceRepository invoices, PaymentRequestRepository requests, PaymentWithdrawals withdrawals,
            AuditTrail audit, Tasks tasks, ApplicationEventPublisher events, Commissions commissions) {
        this.invoices = invoices;
        this.requests = requests;
        this.withdrawals = withdrawals;
        this.audit = audit;
        this.tasks = tasks;
        this.events = events;
        this.commissions = commissions;
    }

    /**
     * Échéancier de l'objet, dans la transaction de l'appelant : la première échéance (ou toute la prime sans
     * échéancier), payée par {@code firstPayment} et lettrée, puis les échéances suivantes émises, aux montants et
     * dates de l'échéancier, sous des numéros consécutifs.
     *
     * @throws BusinessException 409 si le paiement n'est pas confirmé, porte une autre échéance ou un autre montant
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public List<Invoice> issueSchedule(String subjectType, UUID subjectId, String subjectLabel, UUID partyId,
            SalePrice price, LocalDate effectiveDate, PaymentRequest firstPayment, Instant at, String by) {
        TenantContext.require();
        List<Invoice> drafts = drafts(subjectType, subjectId, subjectLabel, partyId, 1, price, effectiveDate, at, by);
        Invoice first = drafts.getFirst();
        if (firstPayment.status() != PaymentStatus.CONFIRMED || firstPayment.instalment() != 1
                || firstPayment.amount().compareTo(first.total()) != 0
                || !firstPayment.currency().equals(first.currency())) {
            throw new BusinessException(ErrorCode.INVALID_STATE_TRANSITION, LocalizedMessage.of(
                    "Le paiement " + firstPayment.reference() + " (" + firstPayment.amount().toPlainString() + " "
                            + firstPayment.currency() + ") ne règle pas la première échéance de " + subjectLabel + " ("
                            + first.total().toPlainString() + " " + first.currency() + ").",
                    "Payment " + firstPayment.reference() + " (" + firstPayment.amount().toPlainString() + " "
                            + firstPayment.currency() + ") does not settle the first instalment of " + subjectLabel
                            + " (" + first.total().toPlainString() + " " + first.currency() + ")."));
        }
        List<Invoice> issued = new ArrayList<>();
        for (Invoice draft : drafts) {
            Invoice numbered = numbered(draft, at);
            issued.add(invoices.insert(draft.instalment() == 1 ? numbered.paid(firstPayment) : numbered));
        }
        return List.copyOf(issued);
    }

    /**
     * Échéancier du terme {@code term} d'un renouvellement (§5.7), dans la transaction de l'appelant : toutes les
     * échéances du prix {@code price} (ou toute la prime sans échéancier, due le {@code startsOn}) émises, sans
     * paiement, sous des numéros consécutifs ; chacune se paie comme une échéance.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public List<Invoice> issueTerm(Actor actor, String subjectType, UUID subjectId, String subjectLabel, UUID partyId,
            int term, SalePrice price, LocalDate startsOn, Instant at) {
        TenantContext.require();
        List<Invoice> issued = new ArrayList<>();
        for (Invoice draft : drafts(subjectType, subjectId, subjectLabel, partyId, term, price, startsOn, at,
                actor.username())) {
            Invoice premium = invoices.insert(numbered(draft, at));
            record("invoice.issued", premium, actor, Map.of("term", term,
                    "instalment", premium.instalment() + "/" + premium.instalments(),
                    "amount", CashDesk.plain(premium.total()) + " " + premium.currency()));
            issued.add(premium);
        }
        return List.copyOf(issued);
    }

    /**
     * Annule les échéances émises (non payées) du terme {@code term} de l'objet, dans la transaction de l'appelant, et
     * retire leurs demandes de paiement actives : la proposition de renouvellement qu'elles réglaient est revue,
     * retirée, refusée ou expirée. Les échéances payées restent payées.
     *
     * @return les échéances annulées, dans l'ordre de l'échéancier
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public List<Invoice> cancelTerm(Actor actor, UUID subjectId, int term, String reason, Instant at) {
        TenantContext.require();
        List<Invoice> cancelled = new ArrayList<>();
        for (Invoice invoice : invoices.forSubjectId(subjectId)) {
            if (invoice.kind() != InvoiceKind.PREMIUM || invoice.status() != InvoiceStatus.ISSUED
                    || !Integer.valueOf(term).equals(invoice.term())) {
                continue;
            }
            Invoice current = invoices.findForUpdate(invoice.id()).orElseThrow();
            if (current.status() != InvoiceStatus.ISSUED) {
                continue;
            }
            requests.active(OBJECT_TYPE, current.id()).ifPresent(active -> withdrawals.withdraw(active, actor, at));
            Invoice done = save(current.cancelled(at, actor.username(), reason), current);
            record("invoice.cancelled", done, actor, Map.of("term", term, "reason", reason));
            commissions.cancelled(done, actor, at);
            cancelled.add(done);
        }
        return List.copyOf(cancelled);
    }

    /**
     * Lettre l'échéance émise que règle {@code payment} (sujet {@code INVOICE}, confirmé, du montant de l'échéance)
     * et publie {@link InvoicePaid}, dans la transaction de l'appelant.
     *
     * @throws BusinessException 409 si la quittance n'est pas une prime émise ou si le paiement ne la règle pas
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public Invoice markPaid(PaymentRequest payment, Instant at) {
        TenantContext.require();
        Invoice current = (OBJECT_TYPE.equals(payment.subjectType())
                        ? invoices.findForUpdate(payment.subjectId())
                        : Optional.<Invoice>empty())
                .orElseThrow(() -> new IllegalArgumentException(
                        "Le paiement " + payment.reference() + " ne porte pas une quittance"));
        if (current.kind() != InvoiceKind.PREMIUM || current.status() != InvoiceStatus.ISSUED
                || payment.status() != PaymentStatus.CONFIRMED || payment.amount().compareTo(current.total()) != 0
                || !payment.currency().equals(current.currency())) {
            throw new BusinessException(ErrorCode.INVALID_STATE_TRANSITION, LocalizedMessage.of(
                    "Le paiement " + payment.reference() + " ne règle pas la quittance " + current.number() + " ("
                            + current.status() + ", " + CashDesk.plain(current.total()) + " " + current.currency()
                            + ").",
                    "Payment " + payment.reference() + " does not settle invoice " + current.number() + " ("
                            + current.status() + ", " + CashDesk.plain(current.total()) + " " + current.currency()
                            + ")."));
        }
        Invoice paid = save(current.paid(payment), current);
        Actor system = new Actor("system:billing", "system:billing", Set.of());
        record("invoice.paid", paid, system, Map.of("payment", payment.reference(), "method", payment.method()));
        commissions.paid(paid, at);
        events.publishEvent(new InvoicePaid(paid.id(), paid.subjectId(), paid.number(), paid.instalment(),
                paid.term()));
        return paid;
    }

    /**
     * Lettrage d'une échéance, dans la transaction de la confirmation de son paiement (espèces, virement ou chèque
     * validé, notification ou interrogation Orange Money). Une quittance qui n'est plus une prime à payer (annulée par
     * une résiliation, déjà payée) n'est pas touchée : la confirmation tardive suit la règle d'anomalie des paiements.
     */
    @EventListener
    void on(PaymentConfirmed confirmed) {
        if (!OBJECT_TYPE.equals(confirmed.subjectType())) {
            return;
        }
        Optional<Invoice> current = invoices.findForUpdate(confirmed.subjectId());
        Optional<PaymentRequest> payment = requests.find(confirmed.paymentId());
        if (current.isEmpty() || payment.isEmpty()) {
            LOG.warn("Paiement {} confirmé pour une quittance introuvable {}", confirmed.reference(),
                    confirmed.subjectId());
            return;
        }
        Invoice invoice = current.get();
        if (invoice.kind() != InvoiceKind.PREMIUM || invoice.status() != InvoiceStatus.ISSUED
                || confirmed.amount().compareTo(invoice.total()) != 0
                || !confirmed.currency().equals(invoice.currency())) {
            LOG.warn("Paiement {} confirmé sans lettrage : quittance {} {} de {} {}", confirmed.reference(),
                    invoice.number(), invoice.status(), invoice.total().toPlainString(), invoice.currency());
            return;
        }
        PaymentRequest paying = payment.get();
        markPaid(paying, paying.confirmedAt() == null ? Instant.now() : paying.confirmedAt());
    }

    /**
     * Applique le règlement d'une résiliation ou d'une annulation de l'objet {@code subjectId}, dans la transaction de
     * l'appelant, qui a verrouillé ses quittances : annule les primes émises {@code toCancel} (et retire leurs demandes
     * de paiement actives), émet la quittance de remboursement s'il y en a une et ouvre la tâche de remboursement de
     * l'administrateur.
     *
     * @return la quittance de remboursement, vide s'il n'y a rien à rembourser
     * @throws BusinessException 409 si une quittance à annuler n'est plus une prime émise
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public Optional<Invoice> settle(Actor actor, UUID subjectId, Settlement settlement, RefundReason reason,
            String cancelReason, Instant at) {
        TenantContext.require();
        for (Invoice target : settlement.toCancel()) {
            Invoice current = invoices.findForUpdate(target.id()).filter(invoice -> invoice.subjectId().equals(subjectId))
                    .orElseThrow(() -> new IllegalArgumentException(
                            "La quittance " + target.number() + " n'est pas de l'objet " + subjectId));
            if (current.kind() != InvoiceKind.PREMIUM || current.status() != InvoiceStatus.ISSUED) {
                throw new BusinessException(ErrorCode.INVALID_STATE_TRANSITION, LocalizedMessage.of(
                        "La quittance " + current.number() + " n'est plus à payer : relisez le contrat.",
                        "Invoice " + current.number() + " is no longer due: read the policy again."));
            }
            requests.active(OBJECT_TYPE, current.id()).ifPresent(active -> withdrawals.withdraw(active, actor, at));
            Invoice cancelled = save(current.cancelled(at, actor.username(), cancelReason), current);
            record("invoice.cancelled", cancelled, actor, Map.of("refundOf", reason.name(), "reason", cancelReason));
            commissions.cancelled(cancelled, actor, at);
        }
        if (settlement.refund() == null) {
            return Optional.empty();
        }
        Invoice model = invoices.firstOf(subjectId)
                .orElseThrow(() -> new IllegalArgumentException("Aucune quittance pour l'objet " + subjectId));
        return Optional.of(refund(actor, model.subjectType(), subjectId, model.subjectLabel(), model.partyId(), null,
                model.currency(), settlement.refund(), reason, at));
    }

    /**
     * Quittance d'un avenant (§5.6), dans la transaction de l'appelant : prime complémentaire émise, sans rang
     * d'échéance, due le {@code dueDate}, qui se paie comme une échéance, si la différence {@code lines} est positive ;
     * quittance de remboursement d'origine {@link RefundReason#ENDORSEMENT} de sa valeur absolue, avec la tâche de
     * remboursement de l'administrateur, si elle est négative ; rien si elle est nulle.
     *
     * @param endorsement numéro de l'avenant (séquence de sa transaction)
     * @param lines différence signée, composante par composante
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public Optional<Invoice> issueEndorsement(Actor actor, String subjectType, UUID subjectId, String subjectLabel,
            UUID partyId, int endorsement, String currency, Lines lines, LocalDate dueDate, Instant at) {
        TenantContext.require();
        int sign = lines.total().signum();
        if (sign == 0) {
            return Optional.empty();
        }
        if (sign < 0) {
            Lines refund = new Lines(lines.netPremium().negate(), lines.policyFee().negate(), lines.taxes().negate(),
                    lines.rounding().negate(), lines.total().negate());
            return Optional.of(refund(actor, subjectType, subjectId, subjectLabel, partyId, endorsement, currency, refund,
                    RefundReason.ENDORSEMENT, at));
        }
        Invoice premium = invoices.insert(new Invoice(null, invoices.nextNumber(year(at)), InvoiceKind.PREMIUM,
                subjectType, subjectId, subjectLabel, partyId, null, null, endorsement, null, dueDate, currency,
                lines.netPremium(), lines.policyFee(), lines.taxes(), List.of(), lines.rounding(), lines.total(),
                InvoiceStatus.ISSUED, null, null, null, null, null, null, null, null, null, null, null, null, null,
                null, at, actor.username(), 0));
        record("invoice.issued", premium, actor, Map.of("endorsement", endorsement,
                "amount", CashDesk.plain(premium.total()) + " " + premium.currency()));
        return Optional.of(premium);
    }

    /** Quittance de remboursement émise et tâche de remboursement de l'administrateur. */
    private Invoice refund(Actor actor, String subjectType, UUID subjectId, String subjectLabel, UUID partyId,
            Integer endorsement, String currency, Lines lines, RefundReason reason, Instant at) {
        Invoice refund = invoices.insert(new Invoice(null, invoices.nextNumber(year(at)), InvoiceKind.REFUND,
                subjectType, subjectId, subjectLabel, partyId, null, null, endorsement, null,
                at.atZone(ZoneOffset.UTC).toLocalDate(), currency, lines.netPremium(), lines.policyFee(),
                lines.taxes(), List.of(), lines.rounding(), lines.total(), InvoiceStatus.ISSUED, null, null, null, null,
                null, null, null, null, reason, null, null, null, null, null, at, actor.username(), 0));
        String amount = CashDesk.plain(refund.total()) + " " + refund.currency();
        record("invoice.refund_issued", refund, actor, Map.of("refundOf", reason.name(), "amount", amount));
        tasks.open(new OpenTask(
                TaskKind.REFUND_PAYMENT,
                LocalizedMessage.of(
                        "Remboursement à effectuer : " + amount + ", quittance " + refund.number() + ", contrat "
                                + refund.subjectLabel(),
                        "Refund to make: " + amount + ", invoice " + refund.number() + ", policy "
                                + refund.subjectLabel()),
                OBJECT_TYPE,
                refund.id(),
                refund.number(),
                "/souscription/contrats/" + subjectId,
                TENANT_ADMIN,
                null,
                Set.of(),
                Set.of(),
                null), actor);
        return refund;
    }

    /**
     * Enregistre le remboursement effectué de la quittance {@code invoiceId} (administrateur du locataire) : par
     * virement, chèque ou Orange Money, sous la référence de l'opération ; jamais en espèces. Ferme la tâche de
     * remboursement et publie {@link InvoiceRefunded}.
     *
     * @throws BusinessException 400 (moyen, référence, note), 403, 404, 409 si la quittance n'est pas un remboursement
     *     émis, 412 si la version ne correspond pas
     */
    @Transactional
    public Invoice recordRefund(Actor actor, UUID invoiceId, LongConsumer ifMatch, String method, String reference,
            String note, Instant at) {
        actor.requireAnyRole(TENANT_ADMIN);
        String operation = CashDesk.text(reference);
        String comment = CashDesk.text(note);
        List<FieldViolation> violations = new ArrayList<>();
        if (method == null || !REFUND_METHODS.contains(method)) {
            violations.add(new FieldViolation("/method", method == null ? "REQUIRED" : "NOT_ALLOWED", LocalizedMessage.of(
                    "Virement (BANK_TRANSFER), chèque (CHEQUE) ou Orange Money (ORANGE_MONEY) : un remboursement ne se"
                            + " fait pas en espèces.",
                    "Bank transfer (BANK_TRANSFER), cheque (CHEQUE) or Orange Money (ORANGE_MONEY): a refund is never"
                            + " made in cash.")));
        }
        if (operation == null) {
            violations.add(new FieldViolation("/reference", "REQUIRED",
                    LocalizedMessage.of("Champ obligatoire.", "Required field.")));
        } else if (operation.length() > 100) {
            violations.add(new FieldViolation("/reference", "TOO_LONG",
                    LocalizedMessage.of("Au plus 100 caractères.", "At most 100 characters.")));
        }
        if (comment != null && comment.length() > 500) {
            violations.add(new FieldViolation("/note", "TOO_LONG",
                    LocalizedMessage.of("Au plus 500 caractères.", "At most 500 characters.")));
        }
        CashDesk.rejectIfAny(violations);
        Invoice current = invoices.findForUpdate(invoiceId).orElseThrow(Invoices::notFound);
        ifMatch.accept(current.version());
        if (current.kind() != InvoiceKind.REFUND || current.status() != InvoiceStatus.ISSUED) {
            throw new BusinessException(ErrorCode.INVALID_STATE_TRANSITION, LocalizedMessage.of(
                    "La quittance " + current.number() + " n'est pas un remboursement à effectuer.",
                    "Invoice " + current.number() + " is not a refund to make."));
        }
        Invoice refunded = save(current.refunded(method, operation, at, actor.username()), current);
        tasks.closeFor(OBJECT_TYPE, refunded.id(), Set.of(TaskKind.REFUND_PAYMENT), "REFUNDED", actor);
        Map<String, Object> details = new LinkedHashMap<>();
        details.put("method", method);
        details.put("reference", operation);
        if (comment != null) {
            details.put("note", comment);
        }
        record("invoice.refunded", refunded, actor, details);
        events.publishEvent(new InvoiceRefunded(refunded.id(), refunded.subjectId(), refunded.number()));
        return refunded;
    }

    /** Quittances d'un objet : les échéances dans l'ordre, puis les remboursements. */
    @Transactional(readOnly = true)
    public List<Invoice> forSubject(String subjectType, UUID subjectId) {
        TenantContext.require();
        return invoices.forSubject(subjectType, subjectId);
    }

    /** Quittances d'un objet, verrouillées jusqu'à la fin de la transaction de l'appelant. */
    @Transactional(propagation = Propagation.MANDATORY)
    public List<Invoice> forSubjectLocked(String subjectType, UUID subjectId) {
        TenantContext.require();
        return invoices.forSubjectLocked(subjectType, subjectId);
    }

    /**
     * Quittance du locataire courant.
     *
     * @throws BusinessException 404 hors du locataire
     */
    @Transactional(readOnly = true)
    public Invoice find(UUID id) {
        TenantContext.require();
        return invoices.find(id).orElseThrow(Invoices::notFound);
    }

    /**
     * Échéances émises des contrats du locataire courant, échues au plus tard le {@code dueBy}, par date d'échéance :
     * celles qu'il faut relancer ou mettre en procédure (§5.7).
     */
    @Transactional(readOnly = true)
    public List<Invoice> unpaidDueBy(LocalDate dueBy) {
        TenantContext.require();
        return invoices.unpaidDueBy(dueBy);
    }

    /**
     * Enregistre la relance {@code offsetDays} de l'échéance, faite le {@code on}, dans la transaction de l'appelant.
     *
     * @return faux si l'échéance a déjà eu cette relance
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean recordReminder(UUID invoiceId, int offsetDays, LocalDate on) {
        TenantContext.require();
        return invoices.insertReminder(invoiceId, offsetDays, on);
    }

    /** Relances de l'échéance, dans l'ordre des décalages. */
    @Transactional(readOnly = true)
    public List<InvoiceReminder> reminders(UUID invoiceId) {
        TenantContext.require();
        return invoices.reminders(List.of(invoiceId));
    }

    /** Relances de ces échéances, par échéance (une échéance sans relance n'y figure pas). */
    @Transactional(readOnly = true)
    public Map<UUID, List<InvoiceReminder>> remindersOf(Collection<UUID> invoiceIds) {
        TenantContext.require();
        Map<UUID, List<InvoiceReminder>> byInvoice = new LinkedHashMap<>();
        for (InvoiceReminder reminder : invoices.reminders(invoiceIds)) {
            byInvoice.computeIfAbsent(reminder.invoiceId(), id -> new ArrayList<>()).add(reminder);
        }
        return byInvoice;
    }

    /** Rattache le PDF de la quittance, dans la transaction de l'appelant. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void attachDocument(UUID invoiceId, UUID documentId) {
        TenantContext.require();
        invoices.attachDocument(invoiceId, documentId);
    }

    /** Échéances du prix {@code price}, à émettre sous le terme {@code term} (toute la prime sans échéancier). */
    private static List<Invoice> drafts(String subjectType, UUID subjectId, String subjectLabel, UUID partyId, int term,
            SalePrice price, LocalDate effectiveDate, Instant at, String by) {
        List<SaleInstalment> schedule = price.schedule();
        SaleInvoice whole = price.invoice();
        List<Invoice> drafts = new ArrayList<>();
        if (schedule.isEmpty()) {
            BigDecimal taxes = whole.taxes().stream().map(SaleTax::amount).reduce(BigDecimal.ZERO, BigDecimal::add);
            drafts.add(premium(subjectType, subjectId, subjectLabel, partyId, term, 1, 1, effectiveDate,
                    price.currency(), new Lines(whole.netPremium(), whole.policyFee(), taxes, whole.rounding(),
                            whole.total()),
                    whole.taxes(), at, by));
        } else {
            for (SaleInstalment instalment : schedule) {
                drafts.add(premium(subjectType, subjectId, subjectLabel, partyId, term, instalment.number(),
                        schedule.size(), instalment.dueDate(), price.currency(),
                        new Lines(instalment.netPremium(), instalment.policyFee(), instalment.taxes(),
                                instalment.rounding(), instalment.amount()),
                        schedule.size() == 1 ? whole.taxes() : List.of(), at, by));
            }
        }
        return drafts;
    }

    private static Invoice premium(String subjectType, UUID subjectId, String subjectLabel, UUID partyId, int term,
            int instalment, int instalments, LocalDate dueDate, String currency, Lines lines, List<SaleTax> taxLines,
            Instant at, String by) {
        return new Invoice(null, null, InvoiceKind.PREMIUM, subjectType, subjectId, subjectLabel, partyId, instalment,
                instalments, null, term, dueDate, currency, lines.netPremium(), lines.policyFee(), lines.taxes(), taxLines,
                lines.rounding(), lines.total(), InvoiceStatus.ISSUED, null, null, null, null, null, null, null, null,
                null, null, null, null, null, null, at, by, 0);
    }

    private Invoice numbered(Invoice draft, Instant at) {
        return new Invoice(null, invoices.nextNumber(year(at)), draft.kind(), draft.subjectType(), draft.subjectId(),
                draft.subjectLabel(), draft.partyId(), draft.instalment(), draft.instalments(), draft.endorsement(), draft.term(),
                draft.dueDate(),
                draft.currency(), draft.netPremium(), draft.policyFee(), draft.taxes(), draft.taxLines(),
                draft.rounding(), draft.total(), draft.status(), null, null, null, null, null, null, null, null, null,
                null, null, null, null, null, draft.issuedAt(), draft.issuedBy(), 0);
    }

    private static int year(Instant at) {
        return at.atZone(ZoneOffset.UTC).getYear();
    }

    private Invoice save(Invoice changed, Invoice current) {
        try {
            return invoices.update(changed, current.version());
        } catch (OptimisticLockingFailureException concurrent) {
            throw new BusinessException(ErrorCode.PRECONDITION_FAILED, LocalizedMessage.of(
                    "La quittance " + current.number() + " a été modifiée entre-temps : relisez-la.",
                    "Invoice " + current.number() + " changed in the meantime: read it again."));
        }
    }

    private void record(String action, Invoice invoice, Actor actor, Map<String, Object> details) {
        audit.record(new AuditRecord(action, OBJECT_TYPE, invoice.id(), invoice.number(), actor, details));
    }

    static BusinessException notFound() {
        return new BusinessException(ErrorCode.RESOURCE_NOT_FOUND,
                LocalizedMessage.of("Quittance introuvable.", "Invoice not found."));
    }
}
