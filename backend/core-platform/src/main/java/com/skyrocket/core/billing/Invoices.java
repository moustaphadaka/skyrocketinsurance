package com.skyrocket.core.billing;

import com.skyrocket.core.common.tenancy.TenantContext;
import com.skyrocket.core.product.SalePrice;
import com.skyrocket.core.product.SalePrice.SaleInstalment;
import com.skyrocket.core.product.SalePrice.SaleInvoice;
import com.skyrocket.core.product.SalePrice.SaleTax;
import com.skyrocket.kernel.error.BusinessException;
import com.skyrocket.kernel.error.ErrorCode;
import com.skyrocket.kernel.error.LocalizedMessage;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Quittances (§5.8) : émission de la quittance de la première échéance d'un contrat, déjà payée et lettrée sur sa
 * demande de paiement confirmée, et lecture des quittances d'un objet. Le montant vient du prix figé ; il doit être celui
 * du paiement, au franc près.
 */
@Service
public class Invoices {

    private final InvoiceRepository invoices;

    Invoices(InvoiceRepository invoices) {
        this.invoices = invoices;
    }

    /**
     * Quittance de la première échéance (ou de toute la prime sans échéancier), payée par {@code payment}, dans la
     * transaction de l'appelant.
     *
     * @throws BusinessException 409 si le paiement n'est pas confirmé, porte une autre échéance ou un autre montant
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public Invoice issueFirstPaid(String subjectType, UUID subjectId, String subjectLabel, SalePrice price,
            LocalDate effectiveDate, PaymentRequest payment, Instant at, String by) {
        TenantContext.require();
        List<SaleInstalment> schedule = price.schedule();
        SaleInvoice whole = price.invoice();
        Invoice draft;
        if (schedule.isEmpty()) {
            BigDecimal taxes = whole.taxes().stream().map(SaleTax::amount).reduce(BigDecimal.ZERO, BigDecimal::add);
            draft = draft(subjectType, subjectId, subjectLabel, 1, effectiveDate, price.currency(),
                    whole.netPremium(), whole.policyFee(), taxes, whole.taxes(), whole.rounding(), whole.total(),
                    payment, at, by);
        } else {
            SaleInstalment first = schedule.getFirst();
            draft = draft(subjectType, subjectId, subjectLabel, schedule.size(), first.dueDate(), price.currency(),
                    first.netPremium(), first.policyFee(), first.taxes(), schedule.size() == 1 ? whole.taxes() : List.of(),
                    first.rounding(), first.amount(), payment, at, by);
        }
        if (payment.status() != PaymentStatus.CONFIRMED || payment.instalment() != 1
                || payment.amount().compareTo(draft.total()) != 0 || !payment.currency().equals(draft.currency())) {
            throw new BusinessException(ErrorCode.INVALID_STATE_TRANSITION, LocalizedMessage.of(
                    "Le paiement " + payment.reference() + " (" + payment.amount().toPlainString() + " "
                            + payment.currency() + ") ne règle pas la première échéance de " + subjectLabel + " ("
                            + draft.total().toPlainString() + " " + draft.currency() + ").",
                    "Payment " + payment.reference() + " (" + payment.amount().toPlainString() + " "
                            + payment.currency() + ") does not settle the first instalment of " + subjectLabel + " ("
                            + draft.total().toPlainString() + " " + draft.currency() + ")."));
        }
        return invoices.insert(draft);
    }

    /** Quittances d'un objet, par échéance. */
    @Transactional(readOnly = true)
    public List<Invoice> forSubject(String subjectType, UUID subjectId) {
        TenantContext.require();
        return invoices.forSubject(subjectType, subjectId);
    }

    private Invoice draft(String subjectType, UUID subjectId, String subjectLabel, int instalments, LocalDate dueDate,
            String currency, BigDecimal netPremium, BigDecimal policyFee, BigDecimal taxes, List<SaleTax> taxLines,
            BigDecimal rounding, BigDecimal total, PaymentRequest payment, Instant at, String by) {
        String number = invoices.nextNumber(at.atZone(ZoneOffset.UTC).getYear());
        return new Invoice(null, number, InvoiceKind.PREMIUM, subjectType, subjectId, subjectLabel, null, 1,
                instalments, dueDate, currency, netPremium, policyFee, taxes, taxLines, rounding, total,
                InvoiceStatus.PAID, payment.id(), payment.reference(), payment.method(), payment.transactionId(),
                payment.confirmedAt(), null, null, null, null, null, null, null, null, null, at, by, 0);
    }
}
