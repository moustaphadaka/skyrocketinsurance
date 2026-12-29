package com.skyrocket.core.common;

import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Paramètres publics de l'API.
 *
 * @param baseUrl URL racine publique de la plateforme, sans barre finale
 * @param problemBaseUri préfixe des types de problème RFC 9457, terminé par une barre
 * @param corsAllowedOrigins origines des applications web autorisées à appeler l'API
 * @param mcpUrl adresse publique du serveur MCP des agents IA (passerelle agent-gateway, ADR-0011)
 */
@ConfigurationProperties("skyrocket.api")
public record ApiProperties(String baseUrl, String problemBaseUri, List<String> corsAllowedOrigins, String mcpUrl) {

    public ApiProperties {
        corsAllowedOrigins = corsAllowedOrigins == null ? List.of() : List.copyOf(corsAllowedOrigins);
    }
}
