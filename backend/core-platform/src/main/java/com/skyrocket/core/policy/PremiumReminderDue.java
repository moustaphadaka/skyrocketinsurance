package com.skyrocket.core.policy;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.UUID;

/**
 * Relance d'une échéance impayée d'un contrat, enregistrée dans la transaction de la passe (§5.8) : avis d'échéance
 * avant la date ({@code offsetDays} négatif), relance après (positif). Le client en est averti par message.
 * {@code instalment} et {@code instalments} sont ceux de la quittance (nuls pour une échéance unique).
 */
public record PremiumReminderDue(UUID policyId, UUID partyId, String policyNumber, String invoiceNumber,
        Integer instalment, Integer instalments, LocalDate dueDate, BigDecimal total, String currency,
        int offsetDays) {}
