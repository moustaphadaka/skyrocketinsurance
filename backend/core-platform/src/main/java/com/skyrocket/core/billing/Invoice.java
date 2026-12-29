package com.skyrocket.core.billing;

import com.skyrocket.core.product.SalePrice.SaleTax;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/**
 * Quittance (§5.8), numérotée {@code QUI-<année>-<n>} : avis de prime d'une échéance n/N d'un contrat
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

    /** Prime émise dont la date d'échéance est passée au jour {@code today} : en retard (une condition, pas un état). */
    public boolean overdue(LocalDate today) {
        return kind == InvoiceKind.PREMIUM && status == InvoiceStatus.ISSUED && dueDate.isBefore(today);
    }
}
