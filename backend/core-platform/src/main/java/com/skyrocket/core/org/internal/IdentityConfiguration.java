package com.skyrocket.core.org.internal;

import com.skyrocket.core.common.security.SecurityProperties;
import com.skyrocket.core.org.IdentityDirectory;
import java.net.http.HttpClient;
import java.time.Duration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.client.RestClient;

/**
 * Annuaire des identités de production : Keycloak, au domaine qui émet les jetons d'accès. Délais courts (connexion
 * 5 s, réponse 10 s) : un annuaire qui ne répond pas devient vite un 503 à retenter plutôt qu'un fil bloqué.
 */
@Configuration
class IdentityConfiguration {

    @Bean
    IdentityDirectory keycloakIdentityDirectory(IdentityProperties identity, SecurityProperties security) {
        HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
        JdkClientHttpRequestFactory requests = new JdkClientHttpRequestFactory(client);
        requests.setReadTimeout(Duration.ofSeconds(10));
        return new KeycloakIdentityDirectory(RestClient.builder().requestFactory(requests), identity, security.issuerUri());
    }
}
