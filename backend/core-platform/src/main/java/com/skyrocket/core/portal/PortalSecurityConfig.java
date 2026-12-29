package com.skyrocket.core.portal;

import static org.springframework.security.config.Customizer.withDefaults;

import com.skyrocket.core.common.security.ProblemAccessDeniedHandler;
import com.skyrocket.core.common.security.ProblemAuthenticationEntryPoint;
import com.skyrocket.core.common.tenancy.TenantResolutionFilter;
import java.util.List;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationConverter;
import org.springframework.security.oauth2.server.resource.web.authentication.BearerTokenAuthenticationFilter;
import org.springframework.security.web.SecurityFilterChain;

/**
 * Sécurité de l'espace client (ADR-0042), chaîne distincte de celle du back-office et prioritaire sur
 * {@code /api/v1/portal/**} : sans état, jetons du portail seulement (décodeur à clé secrète, voir {@link PortalTokens}),
 * droit unique {@code PORTAL_CUSTOMER}, sans aucun rôle du back-office. Publics : la marque, la demande et la
 * vérification d'un code, la session par appareil de confiance. Pas de clé d'idempotence : les réponses de connexion
 * portent des secrets qu'aucun magasin ne doit conserver.
 */
@Configuration
class PortalSecurityConfig {

    static final String CUSTOMER = "PORTAL_CUSTOMER";

    @Bean
    @Order(1)
    SecurityFilterChain portalSecurity(
            HttpSecurity http,
            PortalTokens tokens,
            ProblemAuthenticationEntryPoint authenticationEntryPoint,
            ProblemAccessDeniedHandler accessDeniedHandler)
            throws Exception {
        JwtAuthenticationConverter customer = new JwtAuthenticationConverter();
        customer.setJwtGrantedAuthoritiesConverter(jwt -> List.of(new SimpleGrantedAuthority(CUSTOMER)));
        http.securityMatcher("/api/v1/portal/**")
                .csrf(csrf -> csrf.disable())
                .cors(withDefaults())
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .authorizeHttpRequests(requests -> requests
                        .requestMatchers(HttpMethod.GET, "/api/v1/portal/*/brand")
                        .permitAll()
                        .requestMatchers(HttpMethod.POST, "/api/v1/portal/*/sign-in", "/api/v1/portal/*/sign-in/*/verify",
                                "/api/v1/portal/*/sessions/device")
                        .permitAll()
                        .anyRequest()
                        .hasAuthority(CUSTOMER))
                .oauth2ResourceServer(oauth2 -> oauth2
                        .jwt(jwt -> jwt.decoder(tokens.decoder()).jwtAuthenticationConverter(customer))
                        .authenticationEntryPoint(authenticationEntryPoint)
                        .accessDeniedHandler(accessDeniedHandler))
                .exceptionHandling(errors -> errors.authenticationEntryPoint(authenticationEntryPoint)
                        .accessDeniedHandler(accessDeniedHandler))
                .addFilterAfter(new TenantResolutionFilter(), BearerTokenAuthenticationFilter.class);
        return http.build();
    }
}
