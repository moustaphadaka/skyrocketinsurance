package com.skyrocket.core.quote;

/**
 * États d'un devis (§5.2). {@code REFERRED} attend l'arbitrage d'un renvoi ; {@code DECLINED} est refusé par une règle
 * d'exclusion (la saisie se corrige) ou par l'arbitre (définitif). {@code ACCEPTED} est accepté par le client par code
 * à usage unique. {@code EXPIRED} n'est jamais stocké : un devis émis ou accepté dont la date de validité est passée se
 * lit expiré.
 */
public enum QuoteStatus {
    DRAFT,
    PRICED,
    REFERRED,
    DECLINED,
    ISSUED,
    ACCEPTED,
    SUPERSEDED,
    CANCELLED,
    EXPIRED
}
