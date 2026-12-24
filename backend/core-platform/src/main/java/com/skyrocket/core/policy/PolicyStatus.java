package com.skyrocket.core.policy;

/**
 * États d'un contrat (§5.6). À ce lot, un contrat naît en vigueur ({@code IN_FORCE}) à l'émission payée ;
 * {@code EXPIRED} n'est jamais stocké : un contrat dont le dernier jour couvert est passé se lit expiré.
 */
public enum PolicyStatus {
    IN_FORCE,
    EXPIRED
}
