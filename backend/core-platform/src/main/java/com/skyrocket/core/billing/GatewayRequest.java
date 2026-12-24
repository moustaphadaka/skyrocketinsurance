package com.skyrocket.core.billing;

import java.math.BigDecimal;
import java.time.Instant;

/** Demande transmise à l'opérateur : le payeur reçoit sur son téléphone le montant, le bénéficiaire et le libellé. */
public record GatewayRequest(
        String reference,
        BigDecimal amount,
        String currency,
        String payerPhone,
        MerchantAccount merchant,
        String description,
        Instant expiresAt) {}
