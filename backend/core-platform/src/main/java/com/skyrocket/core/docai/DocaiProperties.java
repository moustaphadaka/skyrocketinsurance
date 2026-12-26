package com.skyrocket.core.docai;

import java.time.Duration;
import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.util.unit.DataSize;

/**
 * IA documentaire ({@code skyrocket.docai}) : emplacements des politiques de décision, lecteur des pièces
 * ({@code none} : lecture indisponible, pièces mises à vérifier après les essais ; {@code specimen} : spécimens de
 * développement, jamais en production ; {@code claude} : modèles Claude, ADR-0013), taille maximale d'un fichier
 * (10 Mo), worker (désactivé par défaut ; intervalle, essais, délai de base des nouveaux essais, doublé à chaque essai).
 */
@ConfigurationProperties("skyrocket.docai")
public record DocaiProperties(Policies policies, String provider, DataSize maxFileSize, Worker worker) {

    public DocaiProperties {
        policies = policies == null ? new Policies(null) : policies;
        provider = provider == null || provider.isBlank() ? "none" : provider;
        maxFileSize = maxFileSize == null ? DataSize.ofMegabytes(10) : maxFileSize;
        worker = worker == null ? new Worker(false, null, 0, null) : worker;
    }

    public record Policies(List<String> locations) {
        public Policies {
            locations = locations == null ? List.of() : List.copyOf(locations);
        }
    }

    public record Worker(boolean enabled, Duration interval, int maxAttempts, Duration retryBase) {
        public Worker {
            interval = interval == null ? Duration.ofSeconds(2) : interval;
            maxAttempts = maxAttempts <= 0 ? 5 : maxAttempts;
            retryBase = retryBase == null ? Duration.ofSeconds(30) : retryBase;
        }
    }
}
