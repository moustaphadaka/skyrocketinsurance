package com.skyrocket.core.messaging;

/** Refus ou silence d'un fournisseur d'envoi ; le message est repris plus tard, puis basculé ou abandonné. */
public class MessageProviderException extends RuntimeException {

    public MessageProviderException(String message) {
        super(message);
    }

    public MessageProviderException(String message, Throwable cause) {
        super(message, cause);
    }
}
