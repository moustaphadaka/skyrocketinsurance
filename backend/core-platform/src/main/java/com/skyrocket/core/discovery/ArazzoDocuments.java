package com.skyrocket.core.discovery;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Pattern;
import org.springframework.core.io.Resource;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.dataformat.yaml.YAMLMapper;

/**
 * Workflows Arazzo de {@code contracts/arazzo}, copiés dans le classpath au build et servis tels quels (§9.9,
 * ADR-0044), avec leur index (titre, workflows, acteurs, risque, prompt MCP). Les documents sont lus au
 * démarrage : un nom demandé ne sert qu'à chercher dans cette table, jamais à lire un fichier.
 */
@Component
public class ArazzoDocuments {

    /** Nom d'un document servi : minuscules, chiffres et tirets, suffixe {@code .arazzo.yaml}. */
    static final Pattern NAME = Pattern.compile("[a-z0-9-]+\\.arazzo\\.yaml");

    /** Un workflow d'un document, tel que l'annonce le catalogue. */
    public record Workflow(String workflowId, String summary, List<String> actors, String agentRisk, String mcpPrompt) {}

    /** Un document Arazzo et ses workflows. */
    public record Document(String name, String title, String summary, List<Workflow> workflows) {}

    private final Map<String, String> sources;
    private final List<Document> index;

    public ArazzoDocuments() {
        this("classpath*:arazzo/*.arazzo.yaml");
    }

    ArazzoDocuments(String pattern) {
        YAMLMapper yaml = new YAMLMapper();
        Map<String, String> loaded = new LinkedHashMap<>();
        List<Document> documents = new ArrayList<>();
        try {
            Resource[] resources = new PathMatchingResourcePatternResolver().getResources(pattern);
            Arrays.sort(resources, Comparator.comparing(Resource::getFilename));
            for (Resource resource : resources) {
                String name = resource.getFilename();
                if (name == null || !NAME.matcher(name).matches()) {
                    throw new IllegalStateException("Nom de workflow Arazzo invalide : " + name);
                }
                String source;
                try (InputStream in = resource.getInputStream()) {
                    source = new String(in.readAllBytes(), StandardCharsets.UTF_8);
                }
                loaded.put(name, source);
                documents.add(describe(name, yaml.readTree(source)));
            }
        } catch (IOException e) {
            throw new UncheckedIOException("Lecture des workflows Arazzo impossible", e);
        }
        this.sources = Collections.unmodifiableMap(loaded);
        this.index = List.copyOf(documents);
    }

    private static Document describe(String name, JsonNode document) {
        List<Workflow> workflows = new ArrayList<>();
        for (JsonNode workflow : document.path("workflows")) {
            List<String> actors = new ArrayList<>();
            workflow.path("x-skyrocket-actors").forEach(actor -> actors.add(actor.asString()));
            JsonNode prompt = workflow.path("x-mcp-prompt").path("name");
            workflows.add(new Workflow(
                    workflow.path("workflowId").asString(),
                    workflow.path("summary").asString(),
                    List.copyOf(actors),
                    workflow.path("x-agent-risk").asString(),
                    prompt.isMissingNode() ? null : prompt.asString()));
        }
        JsonNode info = document.path("info");
        return new Document(name, info.path("title").asString(), info.path("summary").asString(), List.copyOf(workflows));
    }

    /** Index des documents, par nom. */
    public List<Document> index() {
        return index;
    }

    /** Texte YAML du document {@code name}, s'il est servi. */
    public Optional<String> find(String name) {
        return name != null && NAME.matcher(name).matches() ? Optional.ofNullable(sources.get(name)) : Optional.empty();
    }
}
