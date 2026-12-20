package com.skyrocket.core.product.studio.pricing;

import java.math.BigDecimal;
import java.time.LocalDate;

/**
 * Échéance de l'échéancier (§4.3, §6.4) : rang (à partir de 1), date d'échéance, part de la prime nette, coût
 * de police (sur la première seulement), part des taxes, arrondi (signé) et montant à payer. La première échéance
 * porte les restes : la somme des échéances est exactement la quittance.
 */
public record Instalment(
        int number,
        LocalDate dueDate,
        BigDecimal netPremium,
        BigDecimal policyFee,
        BigDecimal taxes,
        BigDecimal rounding,
        BigDecimal amount) {}
