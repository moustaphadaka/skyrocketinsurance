package com.skyrocket.gateway.prompt;

import io.modelcontextprotocol.server.McpServerFeatures.SyncPromptSpecification;
import io.modelcontextprotocol.server.McpServerFeatures.SyncToolSpecification;
import io.modelcontextprotocol.spec.McpError;
import io.modelcontextprotocol.spec.McpSchema;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.io.Resource;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.dataformat.yaml.YAMLMapper;

/**
 * Prompts MCP dérivés des workflows Arazzo (§9.9, ADR-0044). Un workflow marqué {@code x-mcp-prompt} devient un
 * prompt : ses entrées obligatoires sont ses arguments, et son message guide l'agent d'étape en étape. Une étape
 * correspond à un outil par l'{@code operationId} de celui-ci ; une étape sans outil revient à un utilisateur dans
 * l'application. Les workflows de {@code then} sont la suite du parcours, décrite de la même façon.
 */
@Configuration(proxyBeanMethods = false)
public class WorkflowPrompts {

    static final String USER_ACTION = "À faire par un utilisateur dans l'application";
    static final String OPERATION_META = "com.skyrocket/operationId";

    private final ObjectMapper json;

    public WorkflowPrompts(ObjectMapper json) {
        this.json = json;
    }

    /** Un workflow et le document qui le porte. */
    record Workflow(String document, JsonNode node) {

        String id() {
            return node.path("workflowId").asString();
        }
    }

    @Bean
    List<SyncPromptSpecification> workflowPromptSpecifications(ObjectProvider<List<SyncToolSpecification>> tools) {
        Map<String, List<String>> toolsByOperation = new HashMap<>();
        tools.stream().flatMap(List::stream).forEach(tool -> {
            Object operationId = tool.tool().meta() == null ? null : tool.tool().meta().get(OPERATION_META);
            if (operationId != null) {
                toolsByOperation.computeIfAbsent(operationId.toString(), key -> new ArrayList<>())
                        .add(tool.tool().name());
            }
        });
        Map<String, Workflow> workflows = load();
        List<SyncPromptSpecification> prompts = new ArrayList<>();
        Set<String> names = new HashSet<>();
        for (Workflow workflow : workflows.values()) {
            JsonNode prompt = workflow.node().path("x-mcp-prompt");
            if (prompt.isMissingNode()) {
                continue;
            }
            String name = prompt.path("name").asString();
            if (!names.add(name)) {
                throw new IllegalStateException("Prompt MCP déclaré deux fois : " + name);
            }
            List<Workflow> then = new ArrayList<>();
            for (JsonNode next : prompt.path("then")) {
                Workflow found = workflows.get(next.asString());
                if (found == null) {
                    throw new IllegalStateException(
                            "x-mcp-prompt.then de " + workflow.id() + " : workflow inconnu " + next.asString());
                }
                then.add(found);
            }
            prompts.add(specification(name, workflow, then, toolsByOperation));
        }
        return List.copyOf(prompts);
    }

    private SyncPromptSpecification specification(
            String name, Workflow workflow, List<Workflow> then, Map<String, List<String>> toolsByOperation) {
        JsonNode inputs = workflow.node().path("inputs");
        Set<String> required = new LinkedHashSet<>();
        inputs.path("required").forEach(input -> required.add(input.asString()));
        List<McpSchema.PromptArgument> arguments = new ArrayList<>();
        for (Map.Entry<String, JsonNode> property : inputs.path("properties").properties()) {
            arguments.add(new McpSchema.PromptArgument(
                    property.getKey(),
                    property.getKey(),
                    property.getValue().path("description").asString(),
                    required.contains(property.getKey())));
        }
        Map<String, Object> meta = new LinkedHashMap<>();
        meta.put("com.skyrocket/workflowId", workflow.id());
        meta.put("com.skyrocket/arazzo", workflow.document());
        meta.put("com.skyrocket/risk", workflow.node().path("x-agent-risk").asString());
        McpSchema.Prompt prompt = new McpSchema.Prompt(
                name,
                workflow.node().path("summary").asString(),
                workflow.node().path("description").asString(),
                List.copyOf(arguments),
                meta);
        return new SyncPromptSpecification(prompt, (exchange, request) -> {
            Map<String, Object> given = request.arguments() == null ? Map.of() : request.arguments();
            List<String> missing = required.stream()
                    .filter(input -> given.get(input) == null || given.get(input).toString().isBlank())
                    .toList();
            if (!missing.isEmpty()) {
                throw McpError.builder(McpSchema.ErrorCodes.INVALID_PARAMS)
                        .message("Argument(s) obligatoire(s) absent(s) du prompt " + name + " : "
                                + String.join(", ", missing) + ".")
                        .build();
            }
            String text = message(workflow, arguments, given, then, toolsByOperation);
            return new McpSchema.GetPromptResult(
                    workflow.node().path("summary").asString(),
                    List.of(new McpSchema.PromptMessage(McpSchema.Role.USER, new McpSchema.TextContent(text))));
        });
    }

    private String message(
            Workflow workflow,
            List<McpSchema.PromptArgument> arguments,
            Map<String, Object> given,
            List<Workflow> then,
            Map<String, List<String>> toolsByOperation) {
        StringBuilder text = new StringBuilder();
        text.append("Suivez le workflow Arazzo « ").append(workflow.id()).append(" » (")
                .append(workflow.document()).append(") : ").append(workflow.node().path("summary").asString())
                .append(".\n").append(workflow.node().path("description").asString()).append("\n\nValeurs données :\n");
        for (McpSchema.PromptArgument argument : arguments) {
            Object value = given.get(argument.name());
            if (value != null && !value.toString().isBlank()) {
                text.append("- ").append(argument.name()).append(" : ").append(display(value)).append('\n');
            }
        }
        text.append("\nÉtapes :\n");
        steps(text, workflow, toolsByOperation);
        if (!then.isEmpty()) {
            text.append("\nEnsuite, dans l'ordre (les valeurs viennent des étapes précédentes) :\n");
            for (Workflow next : then) {
                text.append("\n").append(next.id()).append(" — ").append(next.node().path("summary").asString())
                        .append(" (rôles ").append(actors(next)).append(" ; risque ")
                        .append(next.node().path("x-agent-risk").asString()).append(")\n");
                steps(text, next, toolsByOperation);
            }
        }
        text.append("\nAppelez les outils dans l'ordre et arrêtez-vous à la première erreur : suivez ses pistes de"
                + " résolution.");
        if (text.indexOf(USER_ACTION) >= 0) {
            text.append(" Une étape « ").append(USER_ACTION).append(" » est hors de vos droits : dites à"
                    + " l'utilisateur ce qu'il doit faire, puis reprenez à l'étape suivante quand il l'a fait.");
        }
        return text.toString();
    }

    private static void steps(StringBuilder text, Workflow workflow, Map<String, List<String>> toolsByOperation) {
        int index = 1;
        for (JsonNode step : workflow.node().path("steps")) {
            String operationId = step.path("operationId").asString();
            List<String> tools = toolsByOperation.getOrDefault(operationId, List.of());
            text.append(index++).append(". ").append(step.path("stepId").asString()).append(" (")
                    .append(operationId).append(") : ").append(step.path("description").asString()).append(" → ")
                    .append(tools.isEmpty() ? USER_ACTION : tools(tools)).append(".\n");
        }
    }

    private static String tools(List<String> tools) {
        return (tools.size() == 1 ? "outil " : "outils ")
                + tools.stream().map(tool -> "`" + tool + "`").collect(Collectors.joining(" ou "));
    }

    private static String actors(Workflow workflow) {
        List<String> actors = new ArrayList<>();
        workflow.node().path("x-skyrocket-actors").forEach(actor -> actors.add(actor.asString()));
        return String.join(", ", actors);
    }

    private String display(Object value) {
        return value instanceof String string ? string : json.writeValueAsString(value);
    }

    /** Workflows des documents {@code arazzo/*.arazzo.yaml} du classpath, par identifiant. */
    static Map<String, Workflow> load() {
        YAMLMapper yaml = new YAMLMapper();
        Map<String, Workflow> workflows = new LinkedHashMap<>();
        try {
            Resource[] resources =
                    new PathMatchingResourcePatternResolver().getResources("classpath*:arazzo/*.arazzo.yaml");
            Arrays.sort(resources, Comparator.comparing(Resource::getFilename));
            for (Resource resource : resources) {
                JsonNode document;
                try (InputStream in = resource.getInputStream()) {
                    document = yaml.readTree(in);
                }
                for (JsonNode node : document.path("workflows")) {
                    Workflow workflow = new Workflow(resource.getFilename(), node);
                    if (workflows.putIfAbsent(workflow.id(), workflow) != null) {
                        throw new IllegalStateException("Workflow Arazzo déclaré deux fois : " + workflow.id());
                    }
                }
            }
        } catch (IOException e) {
            throw new UncheckedIOException("Lecture des workflows Arazzo impossible", e);
        }
        return workflows;
    }
}
