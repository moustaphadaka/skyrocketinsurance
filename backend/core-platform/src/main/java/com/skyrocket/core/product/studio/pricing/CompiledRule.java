package com.skyrocket.core.product.studio.pricing;

import com.skyrocket.core.product.studio.definition.PricingRule;
import dev.cel.runtime.CelRuntime;

/** Règle de souscription compilée : la règle, sa condition prête à l'exécution et son pointeur. */
public record CompiledRule(PricingRule rule, CelRuntime.Program condition, String pointer) {}
