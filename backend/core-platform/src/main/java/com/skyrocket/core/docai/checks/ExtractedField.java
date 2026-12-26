package com.skyrocket.core.docai.checks;

/**
 * Champ lu sur une pièce : valeur (nulle si illisible), confiance de la lecture entre 0 et 1, et zone où il est
 * imprimé, en pixels de l'image envoyée au modèle (nulle si inconnue).
 */
public record ExtractedField(String value, double confidence, Box box) {

    /** Zone d'un champ : coin supérieur gauche, largeur et hauteur en pixels. */
    public record Box(int x, int y, int width, int height) {

        /** Zone utilisable : coordonnées positives et taille non nulle. */
        public static Box of(int x, int y, int width, int height) {
            return x < 0 || y < 0 || width <= 0 || height <= 0 ? null : new Box(x, y, width, height);
        }

        /** Vrai si la zone tient dans une image de {@code imageWidth} × {@code imageHeight}. */
        public boolean within(int imageWidth, int imageHeight) {
            return (long) x + width <= imageWidth && (long) y + height <= imageHeight;
        }
    }

    public ExtractedField(String value, double confidence) {
        this(value, confidence, null);
    }

    /** Vrai si la valeur est présente et non vide. */
    public boolean present() {
        return value != null && !value.isBlank();
    }
}
