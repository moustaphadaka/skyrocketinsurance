package com.skyrocket.core.docai;

import com.skyrocket.core.common.security.Actor;
import com.skyrocket.core.docai.checks.DossierContext;
import com.skyrocket.core.docai.policy.DecisionPolicy;
import com.skyrocket.core.party.PartyService;
import com.skyrocket.core.quote.Quote;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

/**
 * Données du dossier auxquelles une pièce se compare (§7.5) : nom du client, date d'effet, immatriculation et puissance
 * fiscale déclarées dans la saisie du devis aux noms que donne la politique.
 */
@Component
class DossierContexts {

    private final PartyService parties;

    DossierContexts(PartyService parties) {
        this.parties = parties;
    }

    DossierContext of(Actor actor, Quote quote, DecisionPolicy policy) {
        return new DossierContext(parties.find(actor, quote.partyId()).displayName(), quote.effectiveDate(),
                text(quote, policy.plateQuestion()), integer(quote, policy.fiscalPowerVariable()));
    }

    /** Réponse (ou saisie) textuelle du devis ; nulle si absente ou vide. */
    private static String text(Quote quote, String name) {
        JsonNode node = value(quote, name);
        return node == null || node.isNull() || node.asString().isBlank() ? null : node.asString().strip();
    }

    /** Réponse (ou saisie) entière du devis ; nulle si absente ou non numérique. */
    private static Integer integer(Quote quote, String name) {
        JsonNode node = value(quote, name);
        return node != null && node.isNumber() ? node.asInt() : null;
    }

    private static JsonNode value(Quote quote, String name) {
        if (name == null) {
            return null;
        }
        JsonNode answer = quote.answers() == null ? null : quote.answers().get(name);
        return answer != null ? answer : quote.inputs() == null ? null : quote.inputs().get(name);
    }
}
