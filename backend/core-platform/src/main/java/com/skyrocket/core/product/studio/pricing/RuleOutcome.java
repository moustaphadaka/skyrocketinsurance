package com.skyrocket.core.product.studio.pricing;

import com.skyrocket.core.product.LocalizedText;
import com.skyrocket.core.product.studio.definition.RuleEffect;

/** Règle de souscription déclenchée par une tarification : code, effet, message et niveau (renvoi seulement). */
public record RuleOutcome(String code, RuleEffect effect, LocalizedText message, Integer level) {}
