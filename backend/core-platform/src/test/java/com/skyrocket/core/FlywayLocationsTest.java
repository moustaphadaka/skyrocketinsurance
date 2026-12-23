package com.skyrocket.core;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Properties;
import java.util.Set;
import java.util.TreeSet;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.config.YamlPropertiesFactoryBean;
import org.springframework.core.io.ClassPathResource;
import org.springframework.core.io.Resource;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;

/**
 * Chaque profil énumère les dossiers de migration Flyway (un par module) : un module ajouté à une liste et oublié
 * dans l'autre démarre sans ses tables dans ce profil.
 */
class FlywayLocationsTest {

    @ParameterizedTest
    @ValueSource(strings = {"application.yml", "application-dev.yml"})
    void chaque_dossier_de_migration_est_lu_par_le_profil(String file) throws IOException {
        assertThat(locations(file)).containsAll(migrationFolders());
    }

    private static Set<String> migrationFolders() throws IOException {
        Set<String> folders = new TreeSet<>();
        for (Resource script : new PathMatchingResourcePatternResolver().getResources("classpath:db/migration/*/*.sql")) {
            String path = script.getURL().getPath();
            String folder = path.substring(0, path.lastIndexOf('/'));
            folders.add("classpath:db/migration/" + folder.substring(folder.lastIndexOf('/') + 1));
        }
        assertThat(folders).as("dossiers de migration").isNotEmpty();
        return folders;
    }

    private static List<String> locations(String file) {
        YamlPropertiesFactoryBean yaml = new YamlPropertiesFactoryBean();
        yaml.setResources(new ClassPathResource(file));
        Properties properties = Objects.requireNonNull(yaml.getObject());
        List<String> locations = new ArrayList<>();
        for (int index = 0; properties.containsKey("spring.flyway.locations[" + index + "]"); index++) {
            locations.add(properties.getProperty("spring.flyway.locations[" + index + "]"));
        }
        return locations;
    }
}
