package com.skyrocket.core.billing;

import java.math.BigDecimal;
import java.util.UUID;

/** Ligne de commission créée (§5.8, ADR-0050), publiée dans la transaction de l'acte qui la crée. */
public record CommissionComputed(
        UUID lineId,
        UUID subjectId,
        String subjectLabel,
        String intermediary,
        BigDecimal amount,
        String currency,
        CommissionStatus status) {}
