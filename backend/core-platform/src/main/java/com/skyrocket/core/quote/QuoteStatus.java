package com.skyrocket.core.quote;

/**
 * États d'un devis (§5.2). {@code REFERRED} attend l'arbitrage d'un renvoi ; {@code DECLINED} est refusé par une règle
 * d'exclusion (la saisie se corrige) ou par l'arbitre (définitif). {@code ACCEPTED} est accepté par le client par code
 * à usage unique. {@code TRANSFERRED} est transmis par le courtier à la corbeille des agents ; {@code READY_TO_BIND} est
 * pris en charge par un agent, prêt à émettre. Ni l'un ni l'autre n'expire. {@code BOUND} est converti en contrat,
 * définitif. {@code EXPIRED} n'est jamais stocké : un devis émis ou accepté dont la date de validité est passée se
 * lit expiré.
 */
public enum QuoteStatus {
    DRAFT,
    PRICED,
    REFERRED,
    DECLINED,
    ISSUED,
    ACCEPTED,
    TRANSFERRED,
    READY_TO_BIND,
    BOUND,
    SUPERSEDED,
    CANCELLED,
    EXPIRED
}
