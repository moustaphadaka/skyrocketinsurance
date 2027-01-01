package com.skyrocket.core.billing;

import com.skyrocket.core.org.CommissionAcquisition;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.UUID;

/**
 * Ligne de commission d'une quittance (§5.8) : l'intermédiaire et son canal, l'assiette (prime nette de la quittance),
 * le taux effectif en pour cent, le montant à la précision de la devise (négatif pour une reprise), la règle
 * d'acquisition, l'état et la date d'acquisition ; {@code reverses} désigne la ligne qu'une reprise compense.
 */
public record CommissionLine(
        UUID id,
        String subjectType,
        UUID subjectId,
        String subjectLabel,
        UUID invoiceId,
        String invoiceNumber,
        String intermediary,
        String channel,
        String productCode,
        BigDecimal base,
        BigDecimal rate,
        BigDecimal amount,
        String currency,
        CommissionAcquisition acquisition,
        CommissionStatus status,
        LocalDate acquiredOn,
        UUID reverses) {}
