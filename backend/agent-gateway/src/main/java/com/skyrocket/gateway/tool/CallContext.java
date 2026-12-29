package com.skyrocket.gateway.tool;

/**
 * Appel d'outil en cours.
 *
 * @param token jeton d'accès de l'appelant, transmis tel quel au cœur
 * @param tool nom de l'outil MCP appelé
 * @param intent intention déclarée par l'agent, ou null
 */
public record CallContext(String token, String tool, String intent) {}
