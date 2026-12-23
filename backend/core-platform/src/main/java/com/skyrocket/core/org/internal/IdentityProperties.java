package com.skyrocket.core.org.internal;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Compte de service de l'annuaire des identités (client confidentiel Keycloak à compte de service, rôles
 * {@code realm-management} view-users, query-users, manage-users et view-realm). Le domaine et le serveur se
 * déduisent de {@code skyrocket.security.issuer-uri}.
 *
 * @param clientId identifiant du client
 * @param clientSecret secret du client ; en production, variable d'environnement SKYROCKET_IDENTITY_CLIENT_SECRET
 */
@ConfigurationProperties("skyrocket.identity")
public record IdentityProperties(String clientId, String clientSecret) {}
