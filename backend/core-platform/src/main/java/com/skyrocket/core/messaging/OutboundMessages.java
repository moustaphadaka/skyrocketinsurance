package com.skyrocket.core.messaging;

/** Envoi d'un message sortant ; lève 503 {@code MESSAGING_UNAVAILABLE} quand aucun fournisseur n'est configuré. */
public interface OutboundMessages {

    void send(OutboundMessage message);
}
