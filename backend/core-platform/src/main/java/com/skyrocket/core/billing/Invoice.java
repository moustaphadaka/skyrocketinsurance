package com.skyrocket.core.billing;

import com.skyrocket.core.product.SalePrice.SaleTax;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/**
 * Quittance (§5.8), numérotée {@code QUI-<année>-<n>} : avis de prime d'une échéance n/N du terme {@code term} d'un contrat
 * ({@link InvoiceKind#PREMIUM}), ou quittance de remboursement ({@link InvoiceKind#REFUND}, sans échéance), avec son
 * détail (prime nette, accessoires, taxes, arrondi, total ; le détail des taxes quand l'échéance porte toute la prime),
 * son lettrage sur la demande de paiement confirmée, son annulation ou son remboursement effectué, et son PDF.
 */
public record Invoice(
        UUID id,
        String number,
        InvoiceKind kind,
        String subjectType,
        UUID subjectId,
        String subjectLabel,
        UUID partyId,
        Integer instalment,
        Integer instalments,
        Integer endorsement,
        Integer term,
        LocalDate dueDate,
        String currency,
        BigDecimal netPremium,
        BigDecimal policyFee,
        BigDecimal taxes,
        List<SaleTax> taxLines,
        BigDecimal rounding,
        BigDecimal total,
        InvoiceStatus status,
        UUID paymentRequestId,
        String paymentReference,
        String paymentMethod,
        String transactionId,
        Instant paidAt,
        Instant cancelledAt,
        String cancelledBy,
        String cancelReason,
        RefundReason refundOf,
        String refundMethod,
        String refundReference,
        Instant refundedAt,
        String refundedBy,
        UUID documentId,
        Instant issuedAt,
        String issuedBy,
        long version) {

    public Invoice {
        taxLines = taxLines == null ? List.of() : List.copyOf(taxLines);
    }

    /** Prime émise, lettrée sur la demande de paiement confirmée {@code payment}. */
    Invoice paid(PaymentRequest payment) {
        return new Invoice(id, number, kind, subjectType, subjectId, subjectLabel, partyId, instalment, instalments,
                endorsement, term, dueDate, currency, netPremium, policyFee, taxes, taxLines, rounding, total, InvoiceStatus.PAID,
                payment.id(), payment.reference(), payment.method(), payment.transactionId(), payment.confirmedAt(),
                cancelledAt, cancelledBy, cancelReason, refundOf, refundMethod, refundReference, refundedAt, refundedBy,
                documentId, issuedAt, issuedBy, version);
    }

    /** Prime émise annulée par {@code by} pour {@code reason}. */
    Invoice cancelled(Instant at, String by, String reason) {
        return new Invoice(id, number, kind, subjectType, subjectId, subjectLabel, partyId, instalment, instalments,
                endorsement, term, dueDate, currency, netPremium, policyFee, taxes, taxLines, rounding, total, InvoiceStatus.CANCELLED,
                paymentRequestId, paymentReference, paymentMethod, transactionId, paidAt, at, by, reason, refundOf,
                refundMethod, refundReference, refundedAt, refundedBy, documentId, issuedAt, issuedBy, version);
    }

    /** Remboursement émis, effectué par {@code method} sous la référence {@code reference}. */
    Invoice refunded(String method, String reference, Instant at, String by) {
        return new Invoice(id, number, kind, subjectType, subjectId, subjectLabel, partyId, instalment, instalments,
                endorsement, term, dueDate, currency, netPremium, policyFee, taxes, taxLines, rounding, total, InvoiceStatus.REFUNDED,
                paymentRequestId, paymentReference, paymentMethod, transactionId, paidAt, cancelledAt, cancelledBy,
                cancelReason, refundOf, method, reference, at, by, documentId, issuedAt, issuedBy, version);
    }

    /** Prime émise dont la date d'échéance est passée au jour {@code today} : en retard (une condition, pas un état). */
    public boolean overdue(LocalDate today) {
        return kind == InvoiceKind.PREMIUM && status == InvoiceStatus.ISSUED && dueDate.isBefore(today);
    }
}
