package com.skyrocket.core.billing;

import com.skyrocket.core.product.SalePrice.SaleTax;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/**
 * Quittance (§5.8) : avis de prime d'une échéance d'un contrat, numéroté {@code QUI-<année>-<n>}, avec le détail de
 * l'échéance (prime nette, accessoires, taxes, arrondi et total ; le détail des taxes quand l'échéance porte toute la
 * prime) et son lettrage sur la demande de paiement confirmée.
 */
public record Invoice(
        UUID id,
        String number,
        String subjectType,
        UUID subjectId,
        String subjectLabel,
        int instalment,
        int instalments,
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
        Instant issuedAt,
        String issuedBy,
        long version) {

    public Invoice {
        taxLines = taxLines == null ? List.of() : List.copyOf(taxLines);
    }
}
