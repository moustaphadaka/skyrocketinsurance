package com.skyrocket.core.docai;

import java.time.Instant;

/**
 * Audit d'une validation automatique (§7.8) : tirée ({@code SAMPLED}, sans auteur), puis confirmée ou infirmée par un
 * agent avec son motif ; {@code afterIssue} vrai si le contrat était déjà émis (la pièce reste alors validée).
 */
public record PieceAudit(Status status, String reason, String auditedBy, Instant auditedAt, boolean afterIssue) {

    /** État de l'audit. */
    public enum Status { SAMPLED, CONFIRMED, OVERTURNED }

    static PieceAudit sampled() {
        return new PieceAudit(Status.SAMPLED, null, null, null, false);
    }
}
