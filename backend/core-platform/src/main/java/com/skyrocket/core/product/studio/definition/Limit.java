package com.skyrocket.core.product.studio.definition;

import com.skyrocket.kernel.money.Money;
import java.math.BigDecimal;

/**
 * Plafond d'une garantie : montant pour {@link LimitType#FIXED}, pourcentage de la valeur assurée pour
 * {@link LimitType#PERCENT_OF_SUM_INSURED}, ni l'un ni l'autre pour {@link LimitType#UNLIMITED}.
 */
public record Limit(LimitBasis basis, LimitType type, Money amount, BigDecimal percentage) {}
