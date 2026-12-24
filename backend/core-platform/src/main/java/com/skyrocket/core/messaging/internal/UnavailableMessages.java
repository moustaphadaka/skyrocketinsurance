package com.skyrocket.core.messaging.internal;

import com.skyrocket.core.messaging.OutboundMessage;
import com.skyrocket.core.messaging.OutboundMessages;
import com.skyrocket.kernel.error.BusinessException;
import com.skyrocket.kernel.error.ErrorCode;
import com.skyrocket.kernel.error.LocalizedMessage;

/** Aucun fournisseur configuré : tout envoi est refusé (503), rien n'est perdu en silence. */
public class UnavailableMessages implements OutboundMessages {

    @Override
    public void send(OutboundMessage message) {
        throw new BusinessException(ErrorCode.MESSAGING_UNAVAILABLE, LocalizedMessage.of(
                "Aucun fournisseur de SMS ni de WhatsApp n'est configuré : le message n'a pas été envoyé.",
                "No SMS or WhatsApp provider is configured: the message was not sent."));
    }
}
