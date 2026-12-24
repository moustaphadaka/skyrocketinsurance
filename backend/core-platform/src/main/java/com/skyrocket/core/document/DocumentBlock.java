package com.skyrocket.core.document;

import java.util.List;
import java.util.Objects;

/** Bloc d'un document : titre de section, paragraphe, liste de faits (libellé et valeur) ou tableau. */
public sealed interface DocumentBlock {

    /** Titre de section. */
    record Heading(String text) implements DocumentBlock {
        public Heading {
            Objects.requireNonNull(text, "text");
        }
    }

    /** Paragraphe ; un saut de ligne force un retour à la ligne. */
    record Paragraph(String text) implements DocumentBlock {
        public Paragraph {
            Objects.requireNonNull(text, "text");
        }
    }

    /** Liste de faits, en deux colonnes. */
    record Facts(List<Fact> facts) implements DocumentBlock {
        public Facts {
            facts = List.copyOf(facts);
        }
    }

    /** Fait : libellé et valeur. */
    record Fact(String label, String value) {
        public Fact {
            Objects.requireNonNull(label, "label");
            value = value == null ? "" : value;
        }
    }

    /** Tableau : colonnes de même largeur, chaque ligne a une cellule par colonne. */
    record Table(List<String> columns, List<List<String>> rows) implements DocumentBlock {
        public Table {
            columns = List.copyOf(columns);
            rows = rows.stream().map(List::copyOf).toList();
            if (columns.isEmpty()) {
                throw new IllegalArgumentException("Un tableau a au moins une colonne.");
            }
            for (List<String> row : rows) {
                if (row.size() != columns.size()) {
                    throw new IllegalArgumentException("Ligne de " + row.size() + " cellules pour " + columns.size()
                            + " colonnes.");
                }
            }
        }
    }
}
