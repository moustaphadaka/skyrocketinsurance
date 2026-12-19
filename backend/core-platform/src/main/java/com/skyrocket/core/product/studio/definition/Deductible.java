package com.skyrocket.core.product.studio.definition;

import com.skyrocket.kernel.money.Money;
import java.math.BigDecimal;

/**
 * Franchise : montant pour {@link DeductibleType#FIXED}, pourcentage du sinistre pour
 * {@link DeductibleType#PERCENT_OF_CLAIM}, avec minimum et maximum facultatifs.
 */
public record Deductible(DeductibleType type, Money amount, BigDecimal percentage, Money minimum, Money maximum) {}
