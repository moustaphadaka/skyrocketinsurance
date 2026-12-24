package com.skyrocket.core.billing;

/** La passerelle de l'opérateur n'a pas pu traiter l'appel (fournisseur absent, réseau, refus technique). */
public class PaymentGatewayException extends RuntimeException {

    public PaymentGatewayException(String message) {
        super(message);
    }

    public PaymentGatewayException(String message, Throwable cause) {
        super(message, cause);
    }
}
