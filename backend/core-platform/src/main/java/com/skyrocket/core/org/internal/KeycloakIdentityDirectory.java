package com.skyrocket.core.org.internal;

import com.skyrocket.core.org.DirectoryUser;
import com.skyrocket.core.org.IdentityDirectory;
import com.skyrocket.core.org.NewDirectoryUser;
import com.skyrocket.kernel.error.BusinessException;
import com.skyrocket.kernel.error.ErrorCode;
import com.skyrocket.kernel.error.FieldViolation;
import com.skyrocket.kernel.error.LocalizedMessage;
import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.UUID;
import java.util.function.Supplier;
import java.util.regex.Pattern;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.HttpServerErrorException;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.JsonNodeFactory;
import tools.jackson.databind.node.ObjectNode;

/**
 * Annuaire des identités par l'API d'administration de Keycloak, avec un jeton {@code client_credentials} du
 * compte de service, gardé jusqu'à 30 secondes de son expiration. Le locataire d'un utilisateur est son attribut
 * {@code tenant_id} : la recherche filtre sur cet attribut et chaque lecture le revérifie.
 */
class KeycloakIdentityDirectory implements IdentityDirectory {

    static final String TENANT_ATTRIBUTE = "tenant_id";
    static final Pattern BUSINESS_ROLE = Pattern.compile("^[A-Z][A-Z_]*$");
    static final Pattern SAFE_USERNAME = Pattern.compile("^[a-z0-9][a-z0-9._-]{1,62}$");
    static final String PASSWORD_ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZabcdefghijkmnopqrstuvwxyz23456789";
    static final int PASSWORD_LENGTH = 16;

    private final RestClient http;
    private final IdentityProperties properties;
    private final String tokenUri;
    private final String admin;
    private final SecureRandom random = new SecureRandom();

    private String token;
    private Instant tokenExpiry = Instant.EPOCH;

    KeycloakIdentityDirectory(RestClient.Builder builder, IdentityProperties properties, String issuerUri) {
        this.http = builder.build();
        this.properties = properties;
        this.tokenUri = issuerUri + "/protocol/openid-connect/token";
        int realms = issuerUri.indexOf("/realms/");
        if (realms < 0) {
            throw new IllegalArgumentException("Émetteur Keycloak attendu (…/realms/<domaine>) : " + issuerUri);
        }
        this.admin = issuerUri.substring(0, realms) + "/admin" + issuerUri.substring(realms);
    }

    @Override
    public List<DirectoryUser> users(UUID tenant) {
        return call(() -> {
            JsonNode found = get(admin + "/users?q=" + TENANT_ATTRIBUTE + ":" + tenant + "&briefRepresentation=false&first=0&max=1000");
            List<DirectoryUser> users = new ArrayList<>();
            for (JsonNode user : found) {
                if (belongsTo(user, tenant)) {
                    users.add(user(user, businessRoles(user.path("id").asString()).keySet()));
                }
            }
            users.sort(Comparator.comparing(DirectoryUser::username));
            return users;
        });
    }

    @Override
    public Optional<DirectoryUser> user(UUID tenant, String username) {
        return call(() -> find(tenant, username)
                .map(user -> user(user, businessRoles(user.path("id").asString()).keySet())));
    }

    @Override
    public String create(UUID tenant, NewDirectoryUser user) {
        return call(() -> {
            String password = password();
            ObjectNode representation = JsonNodeFactory.instance.objectNode();
            representation.put("username", user.username());
            representation.put("firstName", user.firstName());
            representation.put("lastName", user.lastName());
            representation.put("email", user.email());
            representation.put("enabled", true);
            representation.putObject("attributes").putArray(TENANT_ATTRIBUTE).add(tenant.toString());
            representation.putArray("requiredActions").add("UPDATE_PASSWORD");
            ObjectNode credential = representation.putArray("credentials").addObject();
            credential.put("type", "password");
            credential.put("value", password);
            credential.put("temporary", true);
            ResponseEntity<Void> created = http.post()
                    .uri(URI.create(admin + "/users"))
                    .headers(headers -> headers.setBearerAuth(token()))
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(representation)
                    .retrieve()
                    .toBodilessEntity();
            URI location = created.getHeaders().getLocation();
            if (location == null) {
                throw unavailable("Keycloak n'a pas renvoyé l'adresse de l'utilisateur créé.");
            }
            String path = location.getPath();
            String id = path.substring(path.lastIndexOf('/') + 1);
            mapRoles(HttpMethod.POST, id, representations(user.roles()));
            return password;
        });
    }

    @Override
    public void update(UUID tenant, String username, Set<String> roles, boolean enabled) {
        call(() -> {
            ObjectNode user = (ObjectNode) find(tenant, username).orElseThrow(() -> new BusinessException(
                    ErrorCode.RESOURCE_NOT_FOUND,
                    LocalizedMessage.of("Aucun utilisateur " + username + ".", "No user " + username + ".")));
            String id = user.path("id").asString();
            user.put("enabled", enabled);
            http.put()
                    .uri(URI.create(admin + "/users/" + id))
                    .headers(headers -> headers.setBearerAuth(token()))
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(user)
                    .retrieve()
                    .toBodilessEntity();
            Map<String, JsonNode> current = businessRoles(id);
            Set<String> added = new TreeSet<>(roles);
            added.removeAll(current.keySet());
            List<JsonNode> removed = current.entrySet().stream()
                    .filter(role -> !roles.contains(role.getKey()))
                    .map(Map.Entry::getValue)
                    .toList();
            mapRoles(HttpMethod.POST, id, representations(added));
            mapRoles(HttpMethod.DELETE, id, removed);
            return null;
        });
    }

    /** Représentations des rôles du domaine, dans l'ordre alphabétique. */
    private List<JsonNode> representations(Set<String> roles) {
        return roles.stream().sorted().map(role -> get(admin + "/roles/" + role)).toList();
    }

    /** Ajoute ({@code POST}) ou retire ({@code DELETE}) des rôles du domaine. */
    private void mapRoles(HttpMethod method, String id, List<JsonNode> roles) {
        if (roles.isEmpty()) {
            return;
        }
        ArrayNode representations = JsonNodeFactory.instance.arrayNode();
        for (JsonNode role : roles) {
            ObjectNode representation = representations.addObject();
            representation.put("id", role.path("id").asString());
            representation.put("name", role.path("name").asString());
        }
        http.method(method)
                .uri(URI.create(admin + "/users/" + id + "/role-mappings/realm"))
                .headers(headers -> headers.setBearerAuth(token()))
                .contentType(MediaType.APPLICATION_JSON)
                .body(representations)
                .retrieve()
                .toBodilessEntity();
    }

    private Optional<JsonNode> find(UUID tenant, String username) {
        if (username == null || !SAFE_USERNAME.matcher(username).matches()) {
            return Optional.empty();
        }
        JsonNode found = get(admin + "/users?username=" + URLEncoder.encode(username, StandardCharsets.UTF_8)
                + "&exact=true&briefRepresentation=false");
        for (JsonNode user : found) {
            if (username.equals(user.path("username").asString()) && belongsTo(user, tenant)) {
                return Optional.of(user);
            }
        }
        return Optional.empty();
    }

    /** Rôles métier (en majuscules) de l'utilisateur, par nom, avec leur représentation. */
    private Map<String, JsonNode> businessRoles(String id) {
        Map<String, JsonNode> roles = new TreeMap<>();
        for (JsonNode role : get(admin + "/users/" + id + "/role-mappings/realm")) {
            String name = role.path("name").asString();
            if (BUSINESS_ROLE.matcher(name).matches()) {
                roles.put(name, role);
            }
        }
        return roles;
    }

    private static boolean belongsTo(JsonNode user, UUID tenant) {
        JsonNode values = user.path("attributes").path(TENANT_ATTRIBUTE);
        return values.isArray() && values.size() == 1 && tenant.toString().equals(values.get(0).asString());
    }

    private static DirectoryUser user(JsonNode user, Set<String> roles) {
        return new DirectoryUser(
                user.path("username").asString(),
                user.path("firstName").asString(null),
                user.path("lastName").asString(null),
                user.path("email").asString(null),
                user.path("enabled").asBoolean(false),
                roles);
    }

    private JsonNode get(String uri) {
        return http.get()
                .uri(URI.create(uri))
                .headers(headers -> headers.setBearerAuth(token()))
                .accept(MediaType.APPLICATION_JSON)
                .retrieve()
                .body(JsonNode.class);
    }

    private synchronized String token() {
        Instant now = Instant.now();
        if (token == null || now.isAfter(tokenExpiry.minusSeconds(30))) {
            MultiValueMap<String, String> form = new LinkedMultiValueMap<>();
            form.add("grant_type", "client_credentials");
            form.add("client_id", properties.clientId());
            form.add("client_secret", properties.clientSecret() == null ? "" : properties.clientSecret());
            JsonNode response = http.post()
                    .uri(URI.create(tokenUri))
                    .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                    .body(form)
                    .retrieve()
                    .body(JsonNode.class);
            token = response.path("access_token").asString();
            tokenExpiry = now.plusSeconds(response.path("expires_in").asLong(60));
        }
        return token;
    }

    private String password() {
        while (true) {
            StringBuilder password = new StringBuilder(PASSWORD_LENGTH);
            for (int i = 0; i < PASSWORD_LENGTH; i++) {
                password.append(PASSWORD_ALPHABET.charAt(random.nextInt(PASSWORD_ALPHABET.length())));
            }
            String candidate = password.toString();
            if (candidate.chars().anyMatch(Character::isUpperCase)
                    && candidate.chars().anyMatch(Character::isLowerCase)
                    && candidate.chars().anyMatch(Character::isDigit)) {
                return candidate;
            }
        }
    }

    /** Traduit les erreurs de Keycloak en erreurs de l'API (RFC 9457). */
    private <T> T call(Supplier<T> work) {
        try {
            return work.get();
        } catch (ResourceAccessException | HttpServerErrorException e) {
            throw unavailable("Keycloak ne répond pas : " + e.getMessage());
        } catch (HttpClientErrorException e) {
            if (e.getStatusCode().isSameCodeAs(HttpStatus.CONFLICT)) {
                throw new BusinessException(ErrorCode.RESOURCE_ALREADY_EXISTS, LocalizedMessage.of(
                        "Un utilisateur porte déjà cet identifiant ou ce courriel.",
                        "A user already has this username or email."));
            }
            if (e.getStatusCode().isSameCodeAs(HttpStatus.BAD_REQUEST)) {
                JsonNode body = e.getResponseBodyAs(JsonNode.class);
                String field = body == null ? null : body.path("field").asString(null);
                String message = body == null ? e.getStatusText() : body.path("errorMessage").asString(e.getStatusText());
                throw new BusinessException(
                        ErrorCode.VALIDATION_FAILED,
                        LocalizedMessage.of("L'annuaire refuse l'utilisateur : voir errors.", "The directory rejects the user: see errors."),
                        List.of(new FieldViolation("/" + (field == null ? "username" : field), "REJECTED",
                                LocalizedMessage.same(message))),
                        List.of());
            }
            throw unavailable("Keycloak refuse la requête (" + e.getStatusCode().value() + ") : vérifiez le compte de service.");
        }
    }

    private static BusinessException unavailable(String reason) {
        return new BusinessException(ErrorCode.IDENTITY_PROVIDER_UNAVAILABLE, LocalizedMessage.of(
                "L'annuaire des identités est indisponible ; réessayez dans un instant. " + reason,
                "The identity provider is unavailable; try again in a moment."));
    }
}
