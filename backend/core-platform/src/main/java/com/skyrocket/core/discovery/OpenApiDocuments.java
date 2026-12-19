package com.skyrocket.core.discovery;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.springframework.core.io.Resource;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.JsonNodeFactory;
import tools.jackson.databind.node.ObjectNode;
import tools.jackson.dataformat.yaml.YAMLMapper;

/**
 * Contrats OpenAPI de {@code contracts/openapi}, copiés dans le classpath au build et servis tels quels
 * (§9.3), plus leur agrégation « all ». Une agrégation impossible (chemin décrit deux fois, composant
 * partagé défini différemment) empêche le démarrage.
 */
@Component
public class OpenApiDocuments {

    public static final String ALL = "all";

    private static final Set<String> OPERATIONS = Set.of("get", "put", "post", "delete", "patch", "head", "options", "trace");
    private static final JsonNodeFactory NODES = JsonNodeFactory.instance;

    private final Map<String, JsonNode> documents;

    public OpenApiDocuments() {
        Map<String, JsonNode> modules = load();
        Map<String, JsonNode> all = new LinkedHashMap<>(modules);
        all.put(ALL, merge(modules));
        this.documents = Collections.unmodifiableMap(all);
    }

    /** Contrat d'un module, ou contrat agrégé pour {@value #ALL}. */
    public Optional<JsonNode> find(String module) {
        return Optional.ofNullable(documents.get(module));
    }

    /** Noms des modules disponibles, {@value #ALL} compris. */
    public Set<String> modules() {
        return documents.keySet();
    }

    private static Map<String, JsonNode> load() {
        YAMLMapper yaml = new YAMLMapper();
        Map<String, JsonNode> modules = new LinkedHashMap<>();
        try {
            Resource[] resources = new PathMatchingResourcePatternResolver().getResources("classpath*:openapi/*.yaml");
            java.util.Arrays.sort(resources, java.util.Comparator.comparing(Resource::getFilename));
            for (Resource resource : resources) {
                String name = resource.getFilename().replaceFirst("\\.yaml$", "");
                try (InputStream in = resource.getInputStream()) {
                    modules.put(name, yaml.readTree(in));
                }
            }
        } catch (IOException e) {
            throw new UncheckedIOException("Lecture des contrats OpenAPI impossible", e);
        }
        if (modules.isEmpty()) {
            throw new IllegalStateException("Aucun contrat OpenAPI dans le classpath (openapi/*.yaml)");
        }
        return modules;
    }

    /**
     * Agrège des contrats : chemins, étiquettes et composants réunis ; la sécurité globale de chaque
     * contrat est reportée sur ses opérations, car l'agrégat n'a pas de sécurité globale.
     */
    static JsonNode merge(Map<String, JsonNode> modules) {
        ObjectNode all = NODES.objectNode();
        all.put("openapi", "3.1.0");
        ObjectNode info = all.putObject("info");
        info.put("title", "SkyRocket Insurance — toutes les APIs");
        info.put("version", "1.0.0");
        info.put("description", "Contrat agrégé de tous les modules de la plateforme. Contrats par module : /openapi/{module}.json.");
        var tags = all.putArray("tags");
        Set<String> tagNames = new HashSet<>();
        ObjectNode paths = all.putObject("paths");
        ObjectNode components = all.putObject("components");

        for (Map.Entry<String, JsonNode> module : modules.entrySet()) {
            JsonNode document = module.getValue();
            if (!all.has("servers") && document.has("servers")) {
                all.set("servers", document.get("servers").deepCopy());
            }
            for (JsonNode tag : document.path("tags")) {
                if (tagNames.add(tag.path("name").asString())) {
                    tags.add(tag.deepCopy());
                }
            }
            JsonNode globalSecurity = document.get("security");
            for (Map.Entry<String, JsonNode> path : document.path("paths").properties()) {
                if (paths.has(path.getKey())) {
                    throw new IllegalStateException(
                            "Chemin " + path.getKey() + " décrit par deux contrats (dont " + module.getKey() + ")");
                }
                ObjectNode item = (ObjectNode) path.getValue().deepCopy();
                if (globalSecurity != null) {
                    for (Map.Entry<String, JsonNode> operation : item.properties()) {
                        if (OPERATIONS.contains(operation.getKey()) && !operation.getValue().has("security")) {
                            ((ObjectNode) operation.getValue()).set("security", globalSecurity.deepCopy());
                        }
                    }
                }
                paths.set(path.getKey(), item);
            }
            for (Map.Entry<String, JsonNode> section : document.path("components").properties()) {
                ObjectNode target = components.has(section.getKey())
                        ? (ObjectNode) components.get(section.getKey())
                        : components.putObject(section.getKey());
                for (Map.Entry<String, JsonNode> component : section.getValue().properties()) {
                    JsonNode existing = target.get(component.getKey());
                    if (existing != null && !existing.equals(component.getValue())) {
                        throw new IllegalStateException("Composant " + section.getKey() + "/" + component.getKey()
                                + " défini différemment par le contrat " + module.getKey());
                    }
                    target.set(component.getKey(), component.getValue().deepCopy());
                }
            }
        }
        return all;
    }
}
