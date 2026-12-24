package com.skyrocket.core.product.studio.definition;

/**
 * Type d'une question (§4.2) : texte, nombre, montant (nombre dans la devise du produit), date ISO, liste d'options,
 * oui ou non. Photo, géolocalisation et signature viendront avec les pièces et le parcours mobile.
 */
public enum QuestionType {
    TEXT,
    NUMBER,
    AMOUNT,
    DATE,
    LIST,
    BOOLEAN;

    /** Nombre ou montant : se borne, se lie à une variable {@code NUMBER}. */
    public boolean numeric() {
        return this == NUMBER || this == AMOUNT;
    }
}
