package com.skyrocket.core.common.security.agent;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;
import org.springframework.core.io.Resource;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.dataformat.yaml.YAMLMapper;

/**
 * Opérations des contrats OpenAPI servis par le cœur ({@code classpath:openapi/*.yaml}) et leur risque pour un agent
 * IA ({@code x-agent-risk}). Un chemin concret se rapproche du gabarit le plus précis : le plus de segments
 * littéraux, puis le plus de segments.
 */
public final class OperationRiskCatalog {

    /** Opération d'un contrat. */
    public record Operation(String operationId, AgentRisk risk) {}

    private record Entry(String method, Pattern path, int literals, int segments, Operation operation) {}

    private static final Set<String> METHODS = Set.of("get", "put", "post", "delete", "patch", "head", "options");

    private final List<Entry> entries;

    private OperationRiskCatalog(List<Entry> entries) {
        this.entries = entries.stream()
                .sorted(Comparator.comparingInt(Entry::literals)
                        .reversed()
                        .thenComparing(Comparator.comparingInt(Entry::segments).reversed()))
                .toList();
    }

    /** Catalogue des contrats du classpath. */
    public static OperationRiskCatalog fromClasspath() {
        ObjectMapper yaml = new YAMLMapper();
        List<Entry> entries = new ArrayList<>();
        try {
            for (Resource contract : new PathMatchingResourcePatternResolver().getResources("classpath*:openapi/*.yaml")) {
                try (InputStream in = contract.getInputStream()) {
                    read(yaml.readTree(in), entries);
                }
            }
        } catch (IOException error) {
            throw new UncheckedIOException("Contrats OpenAPI illisibles", error);
        }
        return new OperationRiskCatalog(entries);
    }

    private static void read(JsonNode contract, List<Entry> entries) {
        for (Map.Entry<String, JsonNode> path : contract.path("paths").properties()) {
            String[] segments = path.getKey().substring(1).split("/", -1);
            StringBuilder regex = new StringBuilder();
            int literals = 0;
            for (String segment : segments) {
                regex.append('/');
                if (segment.startsWith("{") && segment.endsWith("}")) {
                    regex.append("[^/]+");
                } else {
                    regex.append(Pattern.quote(segment));
                    literals++;
                }
            }
            Pattern pattern = Pattern.compile(regex.toString());
            for (Map.Entry<String, JsonNode> method : path.getValue().properties()) {
                if (!METHODS.contains(method.getKey())) {
                    continue;
                }
                JsonNode operation = method.getValue();
                entries.add(new Entry(
                        method.getKey().toUpperCase(Locale.ROOT),
                        pattern,
                        literals,
                        segments.length,
                        new Operation(
                                operation.path("operationId").asString(),
                                AgentRisk.of(operation.path("x-agent-risk").asString()))));
            }
        }
    }

    /** L'opération du contrat qui répond à cette méthode et à ce chemin, s'il y en a une. */
    public Optional<Operation> find(String method, String path) {
        String verb = method.toUpperCase(Locale.ROOT);
        return entries.stream()
                .filter(entry -> entry.method().equals(verb) && entry.path().matcher(path).matches())
                .map(Entry::operation)
                .findFirst();
    }

    /** Nombre d'opérations lues. */
    public int size() {
        return entries.size();
    }
}
