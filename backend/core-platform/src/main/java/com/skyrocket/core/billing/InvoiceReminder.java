package com.skyrocket.core.billing;

import java.time.LocalDate;
import java.util.UUID;

/**
 * Relance d'une échéance (§5.7) : avis d'échéance avant la date ({@code offsetDays} négatif), relance d'impayé après
 * (positif), faite le {@code remindedOn}.
 */
public record InvoiceReminder(UUID invoiceId, int offsetDays, LocalDate remindedOn) {}
