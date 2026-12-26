package com.skyrocket.core.docai;

import java.time.Instant;
import java.util.UUID;

/**
 * Pièce déposée au dossier : numéro du dossier (commun aux révisions du devis) et révision du dépôt, type, fichier
 * (nom d'origine, format, taille, empreinte SHA-256 des octets stockés), état, politique de décision (code et version),
 * dépôt, décision (automatique ou humaine), audit par échantillonnage (nul si la pièce n'est pas tirée) et version
 * pour la concurrence optimiste.
 */
public record Piece(
        UUID id,
        String quoteNumber,
        UUID quoteId,
        DocumentType type,
        UUID documentId,
        String fileName,
        String mediaType,
        long size,
        String sha256,
        PieceStatus status,
        String policyCode,
        String policyVersion,
        Instant uploadedAt,
        String uploadedBy,
        Instant decidedAt,
        String decidedBy,
        PieceDecision decision,
        long version,
        PieceAudit audit) {

    public Piece(UUID id, String quoteNumber, UUID quoteId, DocumentType type, UUID documentId, String fileName,
            String mediaType, long size, String sha256, PieceStatus status, String policyCode, String policyVersion,
            Instant uploadedAt, String uploadedBy, Instant decidedAt, String decidedBy, PieceDecision decision,
            long version) {
        this(id, quoteNumber, quoteId, type, documentId, fileName, mediaType, size, sha256, status, policyCode,
                policyVersion, uploadedAt, uploadedBy, decidedAt, decidedBy, decision, version, null);
    }
}
