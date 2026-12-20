package com.skyrocket.core.referential;

/**
 * Filtre des éléments d'une liste : juridiction, parent (ses enfants seulement), {@code roots} (éléments sans parent),
 * texte cherché dans le code et les libellés sans tenir compte des accents ni de la casse, rang après lequel
 * reprendre et nombre maximal d'éléments.
 */
public record ItemQuery(String jurisdiction, String parent, boolean roots, String text, int afterRank, int limit) {}
