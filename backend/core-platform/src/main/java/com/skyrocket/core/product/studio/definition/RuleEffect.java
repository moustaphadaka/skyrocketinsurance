package com.skyrocket.core.product.studio.definition;

/**
 * Effet d'une règle de souscription (§4.2) au P0 : refus ({@code EXCLUSION}), arbitrage par un niveau de
 * délégation ({@code REFERRAL}) ou message sans blocage ({@code WARNING}). Les ajustements imposés et les pièces
 * exigées viendront avec les franchises et les pièces.
 */
public enum RuleEffect {
    EXCLUSION,
    REFERRAL,
    WARNING
}
