package com.skyrocket.core.docai;

/**
 * Qualité d'une pièce déposée : décodable ou non, taille d'origine (page 1 rendue à 200 dpi pour un PDF), netteté
 * (variance du laplacien) et image normalisée envoyée au modèle (JPEG, côté long de 2 500 px au plus ; nulle si la
 * pièce n'est pas décodable). Une pièce trop grande pour être décodée garde la taille lue dans son en-tête.
 */
public record QualityReport(boolean decodable, int width, int height, double sharpness, byte[] normalizedJpeg) {

    static QualityReport undecodable() {
        return new QualityReport(false, 0, 0, 0, null);
    }

    static QualityReport oversized(int width, int height) {
        return new QualityReport(false, width, height, 0, null);
    }
}
