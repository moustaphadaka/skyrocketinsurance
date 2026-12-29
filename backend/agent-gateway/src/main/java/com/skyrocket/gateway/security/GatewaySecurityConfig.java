package com.skyrocket.gateway.security;

import static org.springframework.security.config.Customizer.withDefaults;

import com.skyrocket.gateway.GatewayProperties;
import java.util.List;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.oauth2.core.DelegatingOAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2TokenValidator;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtClaimNames;
import org.springframework.security.oauth2.jwt.JwtClaimValidator;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtValidators;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.security.web.SecurityFilterChain;

/**
 * La passerelle est une ressource protégée OAuth 2.1 (RFC 9728), comme l'exige la spécification MCP : sans jeton,
 * la réponse 401 indique où lire ses métadonnées, qui nomment le serveur d'autorisation. Seuls les jetons émis par
 * le realm et destinés à la passerelle (audience) sont acceptés. Aucune session : chaque requête porte son jeton.
 */
@Configuration
public class GatewaySecurityConfig {

    @Bean
    SecurityFilterChain gatewaySecurity(HttpSecurity http, GatewayProperties gateway) throws Exception {
        http.csrf(csrf -> csrf.disable())
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .authorizeHttpRequests(requests -> requests.requestMatchers("/.well-known/**", "/actuator/health/**")
                        .permitAll()
                        .anyRequest()
                        .authenticated())
                .oauth2ResourceServer(oauth2 -> oauth2.jwt(withDefaults())
                        .protectedResourceMetadata(metadata -> metadata.protectedResourceMetadataCustomizer(
                                resource -> resource.resource(gateway.publicUrl())
                                        .authorizationServers(servers -> {
                                            servers.clear();
                                            servers.add(gateway.issuerUri());
                                        })
                                        .bearerMethods(methods -> {
                                            methods.clear();
                                            methods.add("header");
                                        })
                                        .scopes(scopes -> {
                                            scopes.clear();
                                            scopes.add("openid");
                                            scopes.add("profile");
                                        }))));
        return http.build();
    }

    /** Clés du realm lues à la première validation : le démarrage ne dépend pas de Keycloak. */
    @Bean
    JwtDecoder jwtDecoder(GatewayProperties gateway) {
        NimbusJwtDecoder decoder = NimbusJwtDecoder.withJwkSetUri(
                        gateway.issuerUri() + "/protocol/openid-connect/certs")
                .build();
        decoder.setJwtValidator(validators(gateway));
        return decoder;
    }

    /** Contrôles d'un jeton : durée de validité, émetteur et audience de la passerelle. */
    public static OAuth2TokenValidator<Jwt> validators(GatewayProperties gateway) {
        return new DelegatingOAuth2TokenValidator<>(
                JwtValidators.createDefaultWithIssuer(gateway.issuerUri()),
                new JwtClaimValidator<List<String>>(
                        JwtClaimNames.AUD, audience -> audience != null && audience.contains(gateway.audience())));
    }
}
