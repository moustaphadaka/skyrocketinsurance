package com.skyrocket.core.docai;

import com.skyrocket.kernel.error.LocalizedMessage;
import java.util.UUID;

/**
 * Pièce du dossier refusée, automatiquement, par un agent ou à l'audit : publiée dans la transaction de la décision ;
 * {@code instruction} est la consigne destinée au client (jamais le motif interne de l'agent).
 */
public record DocumentRejected(
        UUID quoteId,
        String quoteReference,
        UUID pieceId,
        UUID partyId,
        DocumentType type,
        LocalizedMessage label,
        LocalizedMessage instruction) {}
