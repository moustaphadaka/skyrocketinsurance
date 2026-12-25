package com.skyrocket.core.docai;

/**
 * Demande de lecture d'une pièce : type attendu, image normalisée (JPEG) et fichier d'origine avec son format.
 */
public record UnderstandingRequest(DocumentType expected, byte[] image, String mediaType, byte[] original,
        String originalMediaType) {
}
