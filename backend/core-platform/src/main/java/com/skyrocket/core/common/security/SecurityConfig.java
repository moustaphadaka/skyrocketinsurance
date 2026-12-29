package com.skyrocket.core.common.security;

import static org.springframework.security.config.Customizer.withDefaults;

import com.skyrocket.core.common.ApiProperties;
import com.skyrocket.core.common.security.agent.AgentAccessFilter;
import com.skyrocket.core.common.security.agent.AgentProperties;
import com.skyrocket.core.common.security.agent.OperationRiskCatalog;
import com.skyrocket.core.common.tenancy.TenantResolutionFilter;
import com.skyrocket.core.common.web.ProblemFactory;
import com.skyrocket.core.common.web.idempotency.IdempotencyFilter;
import com.skyrocket.core.common.web.idempotency.IdempotencyStore;
import java.util.List;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.oauth2.server.resource.web.authentication.BearerTokenAuthenticationFilter;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.CorsConfigurationSource;
import org.springframework.web.cors.UrlBasedCorsConfigurationSource;

/**
 * Sécurité de l'API (§8.8) : serveur de ressources OAuth 2 (jetons Keycloak), sans session ni cookie,
 * réponses d'erreur RFC 9457, métadonnées de ressource protégée (RFC 9728). Les ressources de
 * découverte et le glossaire sont publics. L'espace client ({@code /api/v1/portal/**}) a sa propre chaîne,
 * prioritaire ({@code portal.PortalSecurityConfig}) ; ses jetons (HS256) ne sont pas acceptés ici.
 */
@Configuration
public class SecurityConfig {

    private static final String[] PUBLIC_GET = {
        "/.well-known/**", "/llms.txt", "/openapi/**", "/arazzo", "/arazzo/*", "/api/v1/glossary", "/api/v1/jurisdiction-packs/*", "/api/v1/referentials", "/api/v1/referentials/**",
        "/actuator/health/**", "/error",
        // Boîte des messages de développement : la route n'existe qu'avec skyrocket.messaging.provider=memory.
        "/dev/messages",
        // Téléphone du payeur simulé : la route n'existe qu'avec skyrocket.payments.provider=simulator.
        "/dev/payments",
        // Vérification publique des attestations (QR code) : protégée par la signature de l'adresse, pas par un jeton.
        "/verify/attestations/*",
        // Vérification de l'adresse des accusés WhatsApp par Meta : protégée par le jeton de vérification.
        "/webhooks/messaging/whatsapp"
    };

    private static final String[] PUBLIC_POST = {
        // Notifications de l'opérateur de paiement : authentifiées par leur signature, pas par un jeton.
        "/webhooks/payments/*",
        // Accusés de réception des SMS et WhatsApp : signés (WhatsApp) ou à adresse secrète (Orange).
        "/webhooks/messaging/whatsapp",
        "/webhooks/messaging/orange-sms/*",
        // Réponse du payeur simulé : la route n'existe qu'avec skyrocket.payments.provider=simulator.
        "/dev/payments/**"
    };

    @Bean
    SecurityFilterChain apiSecurity(
            HttpSecurity http,
            ProblemAuthenticationEntryPoint authenticationEntryPoint,
            ProblemAccessDeniedHandler accessDeniedHandler,
            ApiProperties api,
            SecurityProperties security,
            IdempotencyStore idempotencyStore,
            AgentProperties agents,
            ProblemFactory problems)
            throws Exception {
        http.csrf(csrf -> csrf.disable())
                .cors(withDefaults())
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .authorizeHttpRequests(requests -> requests.requestMatchers(HttpMethod.GET, PUBLIC_GET)
                        .permitAll()
                        .requestMatchers(HttpMethod.POST, PUBLIC_POST)
                        .permitAll()
                        .anyRequest()
                        .authenticated())
                .oauth2ResourceServer(oauth2 -> oauth2.jwt(withDefaults())
                        .protectedResourceMetadata(metadata -> metadata.protectedResourceMetadataCustomizer(
                                resource -> resource.resource(api.baseUrl())
                                        .authorizationServers(servers -> {
                                            servers.clear();
                                            servers.add(security.issuerUri());
                                        })
                                        .bearerMethods(methods -> {
                                            methods.clear();
                                            methods.add("header");
                                        })
                                        .scopes(scopes -> {
                                            scopes.clear();
                                            scopes.add("openid");
                                            scopes.add("profile");
                                        })))
                        .authenticationEntryPoint(authenticationEntryPoint)
                        .accessDeniedHandler(accessDeniedHandler))
                .exceptionHandling(errors -> errors.authenticationEntryPoint(authenticationEntryPoint)
                        .accessDeniedHandler(accessDeniedHandler))
                .addFilterAfter(new TenantResolutionFilter(), BearerTokenAuthenticationFilter.class)
                // Les filtres sont créés ici, sans être des beans, pour ne pas être aussi enregistrés comme filtres de
                // servlet. Un appel d'agent refusé l'est avant l'idempotence : sa réponse n'est pas gardée sous la clé.
                .addFilterAfter(
                        new AgentAccessFilter(agents, OperationRiskCatalog.fromClasspath(), problems),
                        TenantResolutionFilter.class)
                // Les clés d'idempotence sont propres au locataire : après sa résolution.
                .addFilterAfter(new IdempotencyFilter(idempotencyStore, problems), AgentAccessFilter.class);
        return http.build();
    }

    @Bean
    CorsConfigurationSource corsConfigurationSource(ApiProperties api) {
        CorsConfiguration cors = new CorsConfiguration();
        cors.setAllowedOrigins(api.corsAllowedOrigins());
        cors.setAllowedMethods(List.of("GET", "POST", "PUT", "PATCH", "DELETE", "OPTIONS"));
        cors.setAllowedHeaders(List.of(
                "Authorization",
                "Content-Type",
                "Accept",
                "Accept-Language",
                "Idempotency-Key",
                "If-Match",
                "traceparent",
                "X-Agent-Intent",
                "X-Agent-Tool"));
        cors.setExposedHeaders(List.of("Content-Language", "ETag", "Location", "Retry-After"));
        cors.setMaxAge(3600L);
        UrlBasedCorsConfigurationSource source = new UrlBasedCorsConfigurationSource();
        source.registerCorsConfiguration("/**", cors);
        return source;
    }
}
