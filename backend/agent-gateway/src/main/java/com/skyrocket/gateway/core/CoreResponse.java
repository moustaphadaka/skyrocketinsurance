package com.skyrocket.gateway.core;

import tools.jackson.databind.JsonNode;

/**
 * Réponse réussie du cœur.
 *
 * @param status code HTTP (2xx)
 * @param body corps JSON, nœud vide s'il n'y en a pas
 * @param etag en-tête ETag, s'il y en a un (version de la ressource, pour If-Match)
 */
public record CoreResponse(int status, JsonNode body, String etag) {}
