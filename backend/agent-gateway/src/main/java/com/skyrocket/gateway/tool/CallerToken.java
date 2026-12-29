package com.skyrocket.gateway.tool;

import io.modelcontextprotocol.common.McpTransportContext;
import io.modelcontextprotocol.server.McpSyncServerExchange;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import org.springframework.ai.mcp.customizer.McpServerCustomizer;
import org.springframework.ai.mcp.server.webmvc.transport.WebMvcStreamableServerTransportProvider;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.web.servlet.function.ServerRequest;

/**
 * Jeton d'accès de la requête MCP en cours. Le transport relève l'en-tête Authorization de chaque requête HTTP dans
 * le contexte de transport ; à défaut, le contexte de sécurité de la requête sert. La passerelle ne garde aucun jeton.
 */
@Configuration(proxyBeanMethods = false)
public class CallerToken {

    static final String AUTHORIZATION = "authorization";
    static final String INTENT = "intent";

    /** Relève, pour chaque requête HTTP MCP, le jeton et l'intention déclarée (en-tête X-Agent-Intent). */
    @Bean
    McpServerCustomizer<WebMvcStreamableServerTransportProvider.Builder> callerTokenExtractor() {
        return builder -> builder.contextExtractor(CallerToken::extract);
    }

    static McpTransportContext extract(ServerRequest request) {
        Map<String, Object> values = new HashMap<>();
        request.headers().header("Authorization").stream().findFirst().ifPresent(value -> values.put(AUTHORIZATION, value));
        request.headers().header("X-Agent-Intent").stream().findFirst().ifPresent(value -> values.put(INTENT, value));
        return McpTransportContext.create(values);
    }

    /** Jeton de l'appelant, sans le préfixe Bearer. */
    public static Optional<String> of(McpSyncServerExchange exchange) {
        Object header = exchange == null ? null : exchange.transportContext().get(AUTHORIZATION);
        if (header instanceof String value && value.regionMatches(true, 0, "Bearer ", 0, 7)) {
            return Optional.of(value.substring(7).strip());
        }
        if (SecurityContextHolder.getContext().getAuthentication() instanceof JwtAuthenticationToken token) {
            return Optional.of(token.getToken().getTokenValue());
        }
        return Optional.empty();
    }

    /** Intention déclarée par l'agent : _meta de l'appel, sinon en-tête X-Agent-Intent ; une ligne ASCII, 200 caractères. */
    public static String intent(McpSyncServerExchange exchange, Map<String, Object> meta) {
        Object value = meta == null ? null : meta.get("com.skyrocket/intent");
        if (value == null && exchange != null) {
            value = exchange.transportContext().get(INTENT);
        }
        if (!(value instanceof String text) || text.isBlank()) {
            return null;
        }
        // Un en-tête HTTP reste en ASCII imprimable : accents retirés, autres caractères remplacés.
        String line = java.text.Normalizer.normalize(text, java.text.Normalizer.Form.NFD)
                .replaceAll("\\p{M}", "")
                .replaceAll("[^\\x20-\\x7E]", "?")
                .strip();
        return line.length() > 200 ? line.substring(0, 200) : line;
    }
}
