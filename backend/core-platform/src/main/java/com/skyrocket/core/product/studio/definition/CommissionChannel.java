package com.skyrocket.core.product.studio.definition;

/**
 * Canal de distribution d'un taux de commission (§4, rubrique « Distribution ») : nature de l'organisation qui vend.
 * Le siège et les directions vendent en direct, sans commission.
 */
public enum CommissionChannel {
    AGENCY,
    POINT_OF_SALE,
    GENERAL_AGENT,
    BROKER
}
