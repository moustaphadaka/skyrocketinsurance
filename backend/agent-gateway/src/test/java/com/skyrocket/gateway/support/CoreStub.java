package com.skyrocket.gateway.support;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * Bouchon du cœur : réponses programmées par méthode et chemin, requêtes reçues notées. Un chemin non programmé
 * reçoit un problème 404, comme le cœur.
 */
public final class CoreStub implements AutoCloseable {

    /** Requête reçue ; en-têtes en minuscules, première valeur. */
    public record Received(String method, String path, String query, Map<String, String> headers, String body) {

        public String header(String name) {
            return headers.get(name.toLowerCase(Locale.ROOT));
        }
    }

    /** Réponse programmée. */
    public record Reply(int status, String body, Map<String, String> headers) {}

    private final HttpServer server;
    private final Map<String, Reply> replies = new ConcurrentHashMap<>();
    private final List<Received> received = new CopyOnWriteArrayList<>();

    private CoreStub(HttpServer server) {
        this.server = server;
    }

    /** Démarre le bouchon sur un port libre. */
    public static CoreStub start() {
        try {
            HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            CoreStub stub = new CoreStub(server);
            server.createContext("/", stub::handle);
            server.start();
            return stub;
        } catch (IOException error) {
            throw new UncheckedIOException(error);
        }
    }

    public String url() {
        return "http://127.0.0.1:" + server.getAddress().getPort();
    }

    /** Oublie les réponses programmées et les requêtes reçues. */
    public void reset() {
        replies.clear();
        received.clear();
    }

    public void on(String method, String path, int status, String body) {
        on(method, path, status, body, Map.of());
    }

    /** Programme une réponse ; un chemin suivi de « ?requête » ne répond qu'à cette requête exacte. */
    public void on(String method, String path, int status, String body, Map<String, String> headers) {
        replies.put(method + " " + path, new Reply(status, body, headers));
    }

    public List<Received> received() {
        return List.copyOf(received);
    }

    public Received last() {
        return received.getLast();
    }

    private void handle(HttpExchange exchange) throws IOException {
        String path = exchange.getRequestURI().getRawPath();
        Map<String, String> headers = new TreeMap<>();
        exchange.getRequestHeaders().forEach((name, values) -> headers.put(name.toLowerCase(Locale.ROOT), values.getFirst()));
        String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
        received.add(new Received(exchange.getRequestMethod(), path, exchange.getRequestURI().getRawQuery(), headers, body));
        String query = exchange.getRequestURI().getRawQuery();
        Reply exact = query == null ? null : replies.get(exchange.getRequestMethod() + " " + path + "?" + query);
        Reply reply = exact != null ? exact : replies.getOrDefault(
                exchange.getRequestMethod() + " " + path,
                new Reply(
                        404,
                        """
                        {"type": "https://api.skyrocket.example/problems/resource-not-found", "title": "Ressource introuvable",
                         "status": 404, "detail": "Aucune ressource à cette adresse.", "code": "RESOURCE_NOT_FOUND",
                         "retryable": false, "errors": [], "remediation": []}""",
                        Map.of("Content-Type", "application/problem+json")));
        byte[] bytes = reply.body() == null ? new byte[0] : reply.body().getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().add(
                "Content-Type", reply.status() >= 400 ? "application/problem+json" : "application/json");
        reply.headers().forEach(exchange.getResponseHeaders()::set);
        exchange.sendResponseHeaders(reply.status(), bytes.length == 0 ? -1 : bytes.length);
        try (var out = exchange.getResponseBody()) {
            out.write(bytes);
        }
    }

    @Override
    public void close() {
        server.stop(0);
    }
}
