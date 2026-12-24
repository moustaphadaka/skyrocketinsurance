package com.skyrocket.core.product.studio.definition;

import com.skyrocket.core.product.LocalizedText;

/**
 * Règle de souscription d'une version (§4.2) : code machine stable, effet, condition CEL sur les variables
 * tarifaires et la formule ({@code plan}), message pour l'intermédiaire et, pour un renvoi, niveau de délégation
 * requis (1 à 3). La forme est vérifiée à la lecture ; la condition et le niveau, par le contrôle {@code PRICING}.
 */
public record PricingRule(String code, RuleEffect effect, String condition, LocalizedText message, Integer level) {}
