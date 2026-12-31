package com.skyrocket.core.org;

import java.time.Instant;

/**
 * État du code de validation d'un administrateur, sans le code ni son empreinte.
 *
 * @param defined vrai si l'administrateur a défini son code
 * @param lockedUntil fin du blocage en cours (cinq codes faux de suite), {@code null} sans blocage
 * @param updatedAt dernière définition ou dernier changement, {@code null} sans code
 */
public record AdminCodeStatus(boolean defined, Instant lockedUntil, Instant updatedAt) {}
