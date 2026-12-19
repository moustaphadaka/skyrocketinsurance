package com.skyrocket.core.common.security;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Paramètres de sécurité.
 *
 * @param issuerUri émetteur des jetons d'accès (realm Keycloak)
 */
@ConfigurationProperties("skyrocket.security")
public record SecurityProperties(String issuerUri) {}
