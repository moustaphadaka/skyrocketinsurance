package com.skyrocket.core;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;

/**
 * Monolithe modulaire de la plateforme (§8.3). Chaque paquet direct de {@code com.skyrocket.core} est
 * un module métier dont les dépendances sont vérifiées par Spring Modulith.
 */
@SpringBootApplication
@ConfigurationPropertiesScan
public class CorePlatformApplication {

    public static void main(String[] args) {
        SpringApplication.run(CorePlatformApplication.class, args);
    }
}
