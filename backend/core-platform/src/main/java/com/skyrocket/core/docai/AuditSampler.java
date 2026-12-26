package com.skyrocket.core.docai;

import java.util.UUID;

/**
 * Tirage des validations automatiques à auditer (§7.8) : déterministe par pièce (empreinte de son identifiant), pour
 * qu'un nouveau passage ne change pas le tirage, et proportionnel au taux de la politique, au dix-millième près.
 */
final class AuditSampler {

    private AuditSampler() {
    }

    /** Vrai si la pièce est tirée pour l'audit au taux {@code rate} (0 : jamais ; 1 : toujours). */
    static boolean sampled(UUID pieceId, double rate) {
        return Integer.toUnsignedLong(pieceId.hashCode()) % 10_000 < Math.round(rate * 10_000);
    }
}
