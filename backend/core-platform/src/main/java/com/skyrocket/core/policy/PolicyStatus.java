package com.skyrocket.core.policy;

/**
 * États d'un contrat (§5.6), lus dans ses versions à une date d'effet ({@link PolicyTimeline#statusOn}) : en vigueur,
 * suspendu (garantie suspendue jusqu'à la remise en vigueur ou au terme), résilié (définitivement, à partir de la date
 * d'effet), annulé (nul depuis son début, à toute date). {@code EXPIRED} n'est jamais stocké : un contrat qu'aucune
 * version ne couvre après son dernier jour couvert se lit expiré.
 */
public enum PolicyStatus {
    IN_FORCE,
    SUSPENDED,
    CANCELLED,
    EXPIRED,
    VOID
}
