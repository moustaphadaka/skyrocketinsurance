package com.skyrocket.core.docai;

import java.util.List;

/**
 * Pièces exigées pour le dossier d'un devis par la politique de son produit, avec la pièce la plus récente de chaque
 * type (nulle si aucune) ; complet quand chaque pièce obligatoire est validée. Sans politique : rien n'est exigé.
 */
public record QuoteDocuments(String policyCode, String policyVersion, boolean complete, List<Requirement> requirements) {

    public QuoteDocuments {
        requirements = List.copyOf(requirements);
    }

    public static QuoteDocuments none() {
        return new QuoteDocuments(null, null, true, List.of());
    }

    /** Pièce exigée (ou facultative) et sa pièce courante. */
    public record Requirement(DocumentType type, boolean required, Piece piece) {

        /** Vrai si la pièce est obligatoire et n'est pas validée. */
        public boolean missing() {
            return required && (piece == null || piece.status() != PieceStatus.VALIDATED);
        }
    }
}
