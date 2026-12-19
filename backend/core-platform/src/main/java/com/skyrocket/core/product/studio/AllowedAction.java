package com.skyrocket.core.product.studio;

import com.skyrocket.core.product.studio.lifecycle.Decision;

/**
 * Action de l'atelier et ce qu'en dit la politique pour l'appelant : permise, ou refusée avec un code
 * stable et une explication dans la langue de la réponse (§9.4).
 */
public record AllowedAction(String action, boolean allowed, String reason, String explanation) {

    static AllowedAction of(Decision decision, String language) {
        return new AllowedAction(
                decision.action().name(),
                decision.allowed(),
                decision.reason() == null ? null : decision.reason().name(),
                decision.explanation() == null ? null : decision.explanation().in(language));
    }
}
