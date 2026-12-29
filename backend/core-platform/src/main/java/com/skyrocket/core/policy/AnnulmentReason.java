package com.skyrocket.core.policy;

import java.math.BigDecimal;

/**
 * Motifs d'annulation du contrat (§5.6) : l'erreur d'émission, possible seulement avant la prise d'effet, rembourse la
 * prime entière (le contrat n'a jamais existé) ; la nullité (fausse déclaration intentionnelle, art. 18 du Code CIMA)
 * relève de l'assureur, demande le pouvoir de résilier de la délégation et laisse les primes acquises à l'assureur
 * (à valider par la DJ et la Finance ⚠️).
 */
public enum AnnulmentReason {
    ISSUANCE_ERROR(false),
    NULLITY(true);

    private final boolean insurerInitiated;

    AnnulmentReason(boolean insurerInitiated) {
        this.insurerInitiated = insurerInitiated;
    }

    /** Annulation à l'initiative de l'assureur. */
    public boolean insurerInitiated() {
        return insurerInitiated;
    }

    /** Remboursement dû sur la prime TTC du contrat : entière pour l'erreur d'émission, nulle pour la nullité. */
    public BigDecimal refund(BigDecimal total) {
        return this == ISSUANCE_ERROR ? total : BigDecimal.ZERO.setScale(total.scale());
    }
}
