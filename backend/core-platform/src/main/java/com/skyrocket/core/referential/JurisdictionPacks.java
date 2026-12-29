package com.skyrocket.core.referential;

import com.skyrocket.core.referential.internal.JurisdictionPackProperties;
import com.skyrocket.core.referential.internal.JurisdictionPackReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.io.Resource;
import org.springframework.core.io.support.ResourcePatternResolver;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/**
 * Packs juridictionnels connus de la plateforme, lus au démarrage depuis {@code skyrocket.jurisdiction-packs.locations}.
 * Le démarrage échoue si un pack est invalide, si un fichier ne porte pas le nom de son contenu
 * ({@code <JURIDICTION>/<version>.json}) ou si deux packs d'une juridiction partagent une version ou une date d'effet.
 */
@Component
public class JurisdictionPacks {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private final List<JurisdictionPack> packs;

    @Autowired
    public JurisdictionPacks(JurisdictionPackProperties properties, ResourcePatternResolver resolver) {
        this(load(properties.locations(), resolver));
    }

    public JurisdictionPacks(List<JurisdictionPack> packs) {
        List<JurisdictionPack> sorted = new ArrayList<>(packs);
        sorted.sort(Comparator.comparing(JurisdictionPack::jurisdiction).thenComparing(JurisdictionPack::effectiveFrom));
        Map<String, JurisdictionPack> versions = new HashMap<>();
        Map<String, JurisdictionPack> dates = new HashMap<>();
        for (JurisdictionPack pack : sorted) {
            if (versions.putIfAbsent(pack.id(), pack) != null) {
                throw new IllegalStateException("Pack juridictionnel en double : " + pack.id() + ".");
            }
            JurisdictionPack sameDate = dates.putIfAbsent(pack.jurisdiction() + " " + pack.effectiveFrom(), pack);
            if (sameDate != null) {
                throw new IllegalStateException("Les packs " + sameDate.id() + " et " + pack.id()
                        + " entrent en vigueur le même jour (" + pack.effectiveFrom() + ").");
            }
        }
        this.packs = List.copyOf(sorted);
    }

    /** Lit les packs des emplacements donnés ; nom de fichier et contenu doivent concorder. */
    public static List<JurisdictionPack> load(List<String> locations, ResourcePatternResolver resolver) {
        List<JurisdictionPack> packs = new ArrayList<>();
        for (String location : locations) {
            Resource[] resources;
            try {
                resources = resolver.getResources(location);
            } catch (IOException e) {
                throw new UncheckedIOException("Emplacement de packs illisible : " + location, e);
            }
            for (Resource resource : resources) {
                packs.add(read(resource));
            }
        }
        return packs;
    }

    private static JurisdictionPack read(Resource resource) {
        String path = path(resource);
        JurisdictionPack pack;
        try (InputStream in = resource.getInputStream()) {
            pack = JurisdictionPackReader.read(path, JSON.readTree(in));
        } catch (IOException e) {
            throw new UncheckedIOException("Pack juridictionnel illisible : " + path, e);
        }
        String expected = pack.jurisdiction() + "/" + pack.version() + ".json";
        if (!path.endsWith("/" + expected) && !path.equals(expected)) {
            throw new IllegalStateException("Le fichier " + path + " contient le pack " + pack.id()
                    + " : il doit s'appeler " + expected + ".");
        }
        return pack;
    }

    private static String path(Resource resource) {
        try {
            return resource.getURL().getPath();
        } catch (IOException e) {
            return String.valueOf(resource.getFilename());
        }
    }

    /** Pack de la juridiction en vigueur à la date : celui de plus grande date d'effet inférieure ou égale. */
    public Optional<JurisdictionPack> inForce(String jurisdiction, LocalDate date) {
        JurisdictionPack found = null;
        for (JurisdictionPack pack : packs) {
            if (pack.jurisdiction().equals(jurisdiction) && !pack.effectiveFrom().isAfter(date)) {
                found = pack;
            }
        }
        return Optional.ofNullable(found);
    }

    /** Pack de la juridiction à la version donnée (celle d'un prix figé), vide s'il n'est plus chargé. */
    public Optional<JurisdictionPack> find(String jurisdiction, String version) {
        return packs.stream()
                .filter(pack -> pack.jurisdiction().equals(jurisdiction) && pack.version().equals(version))
                .findFirst();
    }

    /** Tous les packs, par juridiction puis date d'effet. */
    public List<JurisdictionPack> all() {
        return packs;
    }
}
