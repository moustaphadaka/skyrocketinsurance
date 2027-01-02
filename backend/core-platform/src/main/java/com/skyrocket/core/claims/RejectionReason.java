package com.skyrocket.core.claims;

import com.skyrocket.kernel.error.LocalizedMessage;

/** Motif codé du refus de prise en charge, complété d'une explication libre. */
public enum RejectionReason {
    NOT_IN_FORCE(LocalizedMessage.of("Contrat non en vigueur", "Policy not in force")),
    NOT_COVERED(LocalizedMessage.of("Garantie non souscrite", "Coverage not subscribed")),
    LATE_DECLARATION(LocalizedMessage.of("Déclaration tardive", "Late declaration")),
    EXCLUSION(LocalizedMessage.of("Exclusion", "Exclusion")),
    OTHER(LocalizedMessage.of("Autre motif", "Other reason"));

    private final LocalizedMessage label;

    RejectionReason(LocalizedMessage label) {
        this.label = label;
    }

    public LocalizedMessage label() {
        return label;
    }
}
