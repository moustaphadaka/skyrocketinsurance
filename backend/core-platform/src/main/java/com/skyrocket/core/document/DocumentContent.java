package com.skyrocket.core.document;

import java.util.List;
import java.util.Objects;

/**
 * Contenu d'un document à rendre : langue ({@code fr} ou {@code en}), marque du locataire en en-tête, titre, référence
 * (numéro du contrat, de la quittance) répétée sur chaque page, et blocs dans l'ordre.
 */
public record DocumentContent(String language, String brand, String title, String reference, List<DocumentBlock> blocks) {

    public DocumentContent {
        Objects.requireNonNull(language, "language");
        Objects.requireNonNull(brand, "brand");
        Objects.requireNonNull(title, "title");
        Objects.requireNonNull(reference, "reference");
        blocks = List.copyOf(blocks);
    }
}
