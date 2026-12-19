package com.skyrocket.core.product.studio.pricing;

import com.skyrocket.kernel.error.LocalizedMessage;

/** Tarification impossible : pointeur JSON de l'étape ou de la table en cause et message bilingue. */
public final class PricingFailure extends RuntimeException {

    private final String pointer;
    private final transient LocalizedMessage message;

    public PricingFailure(String pointer, LocalizedMessage message) {
        super(message.in("fr"));
        this.pointer = pointer;
        this.message = message;
    }

    public String pointer() {
        return pointer;
    }

    public LocalizedMessage message() {
        return message;
    }
}
