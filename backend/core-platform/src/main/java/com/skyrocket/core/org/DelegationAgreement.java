package com.skyrocket.core.org;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.UUID;

/**
 * Convention de délégation (§3.3) : le porteur ({@code carrier}) délègue au distributeur des produits dans des
 * plafonds, portés par une délégation de titulaire {@code AGREEMENT}. Les entités sont désignées par leur code.
 */
public record DelegationAgreement(
        UUID id,
        String code,
        String reference,
        String carrier,
        String distributor,
        LocalDate signedOn,
        BigDecimal commissionPercent,
        int remittanceDays,
        String bordereauFrequency) {}
