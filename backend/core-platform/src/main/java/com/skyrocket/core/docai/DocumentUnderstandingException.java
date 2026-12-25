package com.skyrocket.core.docai;

/** Panne technique de la lecture (réseau, délai, service indisponible) : la pièce sera relue plus tard. */
public class DocumentUnderstandingException extends RuntimeException {

    public DocumentUnderstandingException(String message) {
        super(message);
    }

    public DocumentUnderstandingException(String message, Throwable cause) {
        super(message, cause);
    }
}
