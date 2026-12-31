package com.skyrocket.core.support;

import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

/**
 * Base des tests d'intégration : application complète sur un PostgreSQL 18 jetable, partagé par tous
 * les tests. Flyway migre avec le rôle propriétaire ; l'application se connecte avec le rôle applicatif,
 * soumis à l'isolation des locataires (RLS), comme en production.
 *
 * <p>L'annuaire des identités est en mémoire ({@link InMemoryIdentityDirectory}) : aucun test ne dépend de Keycloak.
 *
 * <p>L'image se change par la variable d'environnement {@code SKYROCKET_POSTGRES_IMAGE} (miroir).
 */
@SpringBootTest
@AutoConfigureMockMvc
@Import(IntegrationTest.IdentityDirectoryConfiguration.class)
public abstract class IntegrationTest {

    /** Annuaire des identités en mémoire à la place de Keycloak. */
    @TestConfiguration
    public static class IdentityDirectoryConfiguration {

        @Bean
        @Primary
        InMemoryIdentityDirectory inMemoryIdentityDirectory() {
            return new InMemoryIdentityDirectory();
        }
    }

    public static final String APP_USER = "skyrocket_app";
    public static final String APP_PASSWORD = "skyrocket_app_test";

    public static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer(DockerImageName.parse(
                    System.getenv().getOrDefault("SKYROCKET_POSTGRES_IMAGE", "postgres:18-alpine"))
            .asCompatibleSubstituteFor("postgres"));

    static {
        POSTGRES.start();
    }

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", () -> APP_USER);
        registry.add("spring.datasource.password", () -> APP_PASSWORD);
        registry.add("spring.flyway.url", POSTGRES::getJdbcUrl);
        registry.add("spring.flyway.user", POSTGRES::getUsername);
        registry.add("spring.flyway.password", POSTGRES::getPassword);
        // Packs de test aux valeurs fictives et datés hors du temps réel (2000 et 2999) : aucun test ne dépend du jour.
        registry.add("skyrocket.jurisdiction-packs.locations", () -> "classpath*:jurisdiction-packs-test/*/*.json");
        // Clé de cachet du dossier de preuve, générée pour les tests.
        registry.add("skyrocket.evidence.seal-key",
                () -> "MC4CAQAwBQYDK2VwBCIEIBxAyyWhTtOhkDrDrX0+GoirOj3w+R/8betRYxvHLh27");
        // Messages gardés en mémoire, lisibles par les tests.
        // Politique de décision de test (pièces du produit de développement) et lecteur des spécimens.
        registry.add("skyrocket.docai.policies.locations", () -> "classpath*:docai-policies-test/*.json");
        registry.add("skyrocket.docai.provider", () -> "specimen");
        registry.add("skyrocket.messaging.provider", () -> "memory");
        // File d'envoi reprise à la main par les tests (MessageDispatcher.runOnce), jamais en arrière-plan.
        registry.add("skyrocket.messaging.dispatcher.enabled", () -> "false");
        // Secrets des accusés de réception (webhooks) ; les fournisseurs restent ceux de développement.
        registry.add("skyrocket.messaging.whatsapp.app-secret", () -> "secret-d-application-whatsapp-de-test");
        registry.add("skyrocket.messaging.whatsapp.verify-token", () -> "jeton-de-verification-de-test");
        registry.add("skyrocket.messaging.orange.webhook-token", () -> "jeton-des-accuses-orange-de-test");
        registry.add("skyrocket.acceptance.code-key", () -> "0gBKKwEn3NR71bUVAQAgTaa96bE2mPOHCKr7nQYPki0=");
        registry.add("skyrocket.admin-validation.code-key", () -> "s3A46qZIkUg7YT0vrpWPY9XT7jJENWHqu6lKenlBaSk=");
        // Clés de l'espace client (codes de connexion et jetons du client), générées pour les tests.
        registry.add("skyrocket.portal.code-key", () -> "WpLmHl1pZ86BIbN+BVH8Y3HzijzYbYr8OVMt28WdHxM=");
        registry.add("skyrocket.portal.token-key", () -> "BuLi4/2zvuIL4sQLDcRwNzr9HK0BNClDCDFVfYbaIP8=");
        // Préavis de renouvellement de 400 jours : un contrat annuel émis aujourd'hui est dans la fenêtre.
        registry.add("skyrocket.renewals.notice-days", () -> "400");
        // La tâche des renouvellements se lance à la main dans les tests (RenewalSweepTest), jamais à l'heure.
        registry.add("skyrocket.renewals.sweep.enabled", () -> "false");
        // La tâche des relances et de la procédure de non-paiement se lance à la main dans les tests.
        registry.add("skyrocket.receivables.sweep.enabled", () -> "false");
        // Passe des impayés à la demande (POST /dev/receivables/sweep), comme en développement.
        registry.add("skyrocket.receivables.dev-sweep", () -> "true");
        // Clé de signature des adresses de vérification des attestations, générée pour les tests.
        registry.add("skyrocket.attestation.verification-key", () -> "kq3Vw1yJ2bT6N8a0cR4eU7iO9pL5sD3fG1hJ6kM2nQ8=");
        // Paiements mobile money par le simulateur signé (secret de test).
        // Agent IA arrêté (arrêt d'urgence) : ses jetons sont refusés, même en lecture.
        registry.add("skyrocket.agents.clients.skyrocket-mcp-arrete.enabled", () -> "false");
        registry.add("skyrocket.agents.clients.skyrocket-mcp-arrete.max-risk", () -> "low");
        registry.add("skyrocket.payments.provider", () -> "simulator");
        registry.add("skyrocket.payments.simulator.webhook-secret", () -> "secret-de-test-des-notifications-0123456789");
    }
}
