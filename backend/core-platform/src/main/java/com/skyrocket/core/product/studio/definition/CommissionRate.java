package com.skyrocket.core.product.studio.definition;

import java.math.BigDecimal;

/**
 * Taux de commission d'une garantie pour un canal, en pour cent de la prime nette (§4, rubrique « Distribution »).
 * Le contrôle {@code COMMISSIONS} (n°9) le borne à 0–100 et au plafond du pack juridictionnel.
 */
public record CommissionRate(CommissionChannel channel, BigDecimal percent) {}
