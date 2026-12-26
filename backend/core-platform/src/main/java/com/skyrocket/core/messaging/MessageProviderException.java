package com.skyrocket.core.messaging;

/**
 * Refus ou silence d'un fournisseur d'envoi. Un échec reprenable (panne, 5xx, délai, jeton refusé) est repris plus
 * tard ; un échec définitif ({@link #permanent()} : requête refusée, numéro invalide, message sans modèle) ne l'est
 * pas : le WhatsApp bascule aussitôt en SMS, le SMS échoue.
 */
public class MessageProviderException extends RuntimeException {

    private final boolean permanent;

    public MessageProviderException(String message) {
        this(message, false);
    }

    public MessageProviderException(String message, boolean permanent) {
        super(message);
        this.permanent = permanent;
    }

    public MessageProviderException(String message, Throwable cause) {
        super(message, cause);
        this.permanent = false;
    }

    /** Vrai si un nouvel essai échouerait de la même façon. */
    public boolean permanent() {
        return permanent;
    }
}
