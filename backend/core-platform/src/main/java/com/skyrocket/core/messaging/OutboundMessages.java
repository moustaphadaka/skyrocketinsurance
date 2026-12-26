package com.skyrocket.core.messaging;

/**
 * Envoi d'un message sortant, mis en file dans la transaction de l'appelant et envoyé après sa validation ; lève 503
 * {@code MESSAGING_UNAVAILABLE} quand aucun fournisseur ne sert le canal.
 */
public interface OutboundMessages {

    /** Message tiré d'un modèle, rendu dans la langue du client. */
    void send(TemplatedMessage message);

    /** Message à texte libre, sans modèle (usage interne et essais). */
    void send(OutboundMessage message);
}
