package com.skyrocket.gateway.core;

import com.skyrocket.gateway.GatewayProperties;
import com.skyrocket.gateway.tool.CallContext;
import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Map;
import java.util.stream.Collectors;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.MissingNode;

/**
 * Appelle les APIs du cœur avec le jeton de l'appelant : jamais de droits supplémentaires (§9.7). Chaque appel dit
 * quel outil MCP le fait ({@code X-Agent-Tool}) et, si l'agent l'a déclarée, son intention ({@code X-Agent-Intent}) ;
 * le cœur journalise les deux et limite le jeton d'agent au risque déclaré par les contrats.
 */
@Component
public class CoreClient {

    private static final Duration TIMEOUT = Duration.ofSeconds(30);

    private final HttpClient http =
            HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
    private final String base;
    private final ObjectMapper json;

    public CoreClient(GatewayProperties gateway, ObjectMapper json) {
        this.base = gateway.coreUrl().replaceAll("/+$", "");
        this.json = json;
    }

    /** Segment de chemin encodé : une valeur fournie par l'agent ne peut pas changer de ressource. */
    public static String segment(String value) {
        if (value == null || value.isBlank() || value.equals(".") || value.equals("..")) {
            throw new IllegalArgumentException("Identifiant vide ou invalide : « " + value + " ».");
        }
        return URLEncoder.encode(value, StandardCharsets.UTF_8).replace("+", "%20");
    }

    public CoreResponse get(CallContext call, String path, Map<String, String> query) {
        String parameters = query.entrySet().stream()
                .filter(entry -> entry.getValue() != null)
                .map(entry -> URLEncoder.encode(entry.getKey(), StandardCharsets.UTF_8) + "="
                        + URLEncoder.encode(entry.getValue(), StandardCharsets.UTF_8))
                .collect(Collectors.joining("&"));
        return send(call, request(call, parameters.isEmpty() ? path : path + "?" + parameters).GET());
    }

    /** Action : la clé d'idempotence rend la relance sûre (même clé, même effet). */
    public CoreResponse post(CallContext call, String path, Object body, String idempotencyKey) {
        return post(call, path, body, idempotencyKey, null);
    }

    /** Action sur une version lue (If-Match), relançable par sa clé d'idempotence. */
    public CoreResponse post(CallContext call, String path, Object body, String idempotencyKey, String ifMatch) {
        HttpRequest.Builder request = request(call, path)
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body == null ? "" : json.writeValueAsString(body)));
        if (idempotencyKey != null) {
            request.header("Idempotency-Key", idempotencyKey);
        }
        if (ifMatch != null) {
            request.header("If-Match", ifMatch);
        }
        return send(call, request);
    }

    /** Mise à jour d'une version lue : If-Match refuse d'écraser une modification faite entre-temps. */
    public CoreResponse put(CallContext call, String path, Object body, String ifMatch) {
        HttpRequest.Builder request = request(call, path)
                .header("Content-Type", "application/json")
                .PUT(HttpRequest.BodyPublishers.ofString(json.writeValueAsString(body)));
        if (ifMatch != null) {
            request.header("If-Match", ifMatch);
        }
        return send(call, request);
    }

    private HttpRequest.Builder request(CallContext call, String path) {
        if (!path.startsWith("/api/")) {
            throw new IllegalArgumentException("Chemin du cœur inattendu : " + path);
        }
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create(base + path))
                .timeout(TIMEOUT)
                .header("Authorization", "Bearer " + call.token())
                .header("Accept", "application/json")
                .header("Accept-Language", "fr")
                .header("X-Agent-Tool", call.tool());
        if (call.intent() != null) {
            request.header("X-Agent-Intent", call.intent());
        }
        return request;
    }

    private CoreResponse send(CallContext call, HttpRequest.Builder request) {
        HttpResponse<String> response;
        try {
            response = http.send(request.build(), HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        } catch (IOException error) {
            throw CoreProblem.unavailable();
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw CoreProblem.unavailable();
        }
        int status = response.statusCode();
        JsonNode body = read(response.body());
        if (status >= 400) {
            throw body.isObject() ? new CoreProblem(status, body) : CoreProblem.unreadable(status);
        }
        return new CoreResponse(status, body, response.headers().firstValue("ETag").orElse(null));
    }

    private JsonNode read(String body) {
        if (body == null || body.isBlank()) {
            return MissingNode.getInstance();
        }
        try {
            return json.readTree(body);
        } catch (JacksonException notJson) {
            return MissingNode.getInstance();
        }
    }
}
