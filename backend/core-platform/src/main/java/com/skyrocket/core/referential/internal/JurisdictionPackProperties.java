package com.skyrocket.core.referential.internal;

import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Emplacements des packs juridictionnels : motifs de ressources Spring ({@code classpath*:…/*}{@code /*.json}),
 * un fichier par version, rangé sous {@code <JURIDICTION>/<version>.json}.
 *
 * @param locations motifs lus au démarrage ; chaque environnement choisit les siens (production, développement,
 *     tests)
 */
@ConfigurationProperties("skyrocket.jurisdiction-packs")
public record JurisdictionPackProperties(List<String> locations) {

    public JurisdictionPackProperties {
        locations = locations == null ? List.of() : List.copyOf(locations);
    }
}
