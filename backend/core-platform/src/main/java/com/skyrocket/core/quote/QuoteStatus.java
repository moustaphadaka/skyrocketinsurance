package com.skyrocket.core.quote;

/**
 * États d'un devis (§5.2). {@code EXPIRED} n'est jamais stocké : un devis émis dont la date de validité est passée se
 * lit expiré.
 */
public enum QuoteStatus {
    DRAFT,
    PRICED,
    ISSUED,
    SUPERSEDED,
    CANCELLED,
    EXPIRED
}
