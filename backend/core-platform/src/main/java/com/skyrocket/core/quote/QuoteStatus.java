package com.skyrocket.core.quote;

/**
 * États d'un devis (§5.2). {@code REFERRED} attend l'arbitrage d'un renvoi ; {@code DECLINED} est refusé par une règle
 * d'exclusion (la saisie se corrige) ou par l'arbitre (définitif). {@code EXPIRED} n'est jamais stocké : un devis émis
 * dont la date de validité est passée se lit expiré.
 */
public enum QuoteStatus {
    DRAFT,
    PRICED,
    REFERRED,
    DECLINED,
    ISSUED,
    SUPERSEDED,
    CANCELLED,
    EXPIRED
}
