package com.skyrocket.core.policy;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.UUID;

/**
 * Mise en demeure d'une échéance impayée (§5.8, art. 13 du Code CIMA), rangée parmi les documents du contrat : le client
 * en est averti, avec la date de suspension de la garantie à défaut de paiement.
 */
public record FormalNoticeIssued(
        UUID policyId,
        UUID partyId,
        String policyNumber,
        String invoiceNumber,
        Integer instalment,
        Integer instalments,
        LocalDate dueDate,
        BigDecimal total,
        String currency,
        LocalDate noticeOn,
        LocalDate suspensionOn) {}
