package com.skyrocket.gateway;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Paramètres de la passerelle.
 *
 * @param publicUrl adresse publique de la passerelle : identifiant de la ressource protégée (RFC 9728)
 * @param coreUrl adresse du cœur, appelé avec le jeton de l'appelant
 * @param issuerUri émetteur des jetons d'accès (realm Keycloak)
 * @param audience audience exigée dans les jetons : un jeton émis pour une autre application est refusé
 */
@ConfigurationProperties("skyrocket.gateway")
public record GatewayProperties(String publicUrl, String coreUrl, String issuerUri, String audience) {}
