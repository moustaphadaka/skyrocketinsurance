package com.skyrocket.core.messaging.internal;

import com.skyrocket.core.messaging.MessageChannel;
import com.skyrocket.core.messaging.MessageProvider;
import com.skyrocket.core.messaging.MessageProviderException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * SMS par l'API SMS d'Orange (Guinée, Sénégal, Côte d'Ivoire) : jeton OAuth 2 {@code client_credentials} gardé
 * jusqu'à une minute avant son expiration, envoi sur {@code /smsmessaging/v1/outbound/tel:+<expéditeur>/requests} ;
 * la référence du message est la fin de la {@code resourceURL} rendue.
 */
public class OrangeSmsProvider implements MessageProvider {

    /** Réglages : adresse de l'API, identifiants OAuth 2, numéro d'expéditeur (chiffres) et nom affiché. */
    public record Settings(String baseUrl, String clientId, String clientSecret, String sender, String senderName) {

        public Settings {
            require(baseUrl, "base-url");
            require(clientId, "client-id");
            require(clientSecret, "client-secret");
            require(sender, "sender");
            if (!sender.matches("\\d{4,15}")) {
                throw new IllegalStateException("skyrocket.messaging.orange.sender : chiffres seuls, indicatif compris.");
            }
            baseUrl = baseUrl.replaceAll("/+$", "");
        }

        private static void require(String value, String name) {
            if (value == null || value.isBlank()) {
                throw new IllegalStateException("skyrocket.messaging.orange." + name + " est requis pour l'envoi par Orange.");
            }
        }
    }

    static final Duration TOKEN_MARGIN = Duration.ofSeconds(60);
    private static final String NAME = "orange";
    private static final JsonMapper JSON = JsonMapper.builder().build();

    private final RestClient client;
    private final Settings settings;
    private final Clock clock;
    private final URI outbound;
    private String token;
    private Instant tokenRenewal = Instant.MIN;

    public OrangeSmsProvider(RestClient.Builder client, Settings settings, Clock clock) {
        this.client = client.build();
        this.settings = settings;
        this.clock = clock;
        this.outbound = URI.create(settings.baseUrl() + "/smsmessaging/v1/outbound/tel%3A%2B" + settings.sender()
                + "/requests");
    }

    @Override
    public String name() {
        return NAME;
    }

    @Override
    public MessageChannel channel() {
        return MessageChannel.SMS;
    }

    @Override
    public ProviderReceipt send(Delivery delivery) {
        String bearer = token();
        ObjectNode request = JSON.createObjectNode();
        ObjectNode body = request.putObject("outboundSMSMessageRequest");
        body.put("address", "tel:" + delivery.recipient());
        body.put("senderAddress", "tel:+" + settings.sender());
        if (settings.senderName() != null && !settings.senderName().isBlank()) {
            body.put("senderName", settings.senderName());
        }
        body.putObject("outboundSMSTextMessage").put("message", delivery.text());
        String response = ProviderHttp.call(NAME, () -> client.post()
                .uri(outbound)
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + bearer)
                .contentType(MediaType.APPLICATION_JSON)
                .accept(MediaType.APPLICATION_JSON)
                .body(JSON.writeValueAsString(request))
                .exchange((req, res) -> {
                    if (res.getStatusCode().value() == 401) {
                        forget(bearer);
                    }
                    return ProviderHttp.body(NAME, res);
                }));
        String resource = JSON.readTree(response).path("outboundSMSMessageRequest").path("resourceURL").asString("");
        String reference = resource.substring(resource.lastIndexOf('/') + 1);
        return new ProviderReceipt(reference.isBlank() ? "orange-" + delivery.messageId() : reference);
    }

    /** Jeton en cours, redemandé à une minute de son expiration. */
    private synchronized String token() {
        Instant now = clock.instant();
        if (token != null && now.isBefore(tokenRenewal)) {
            return token;
        }
        String basic = Base64.getEncoder().encodeToString((settings.clientId() + ":" + settings.clientSecret())
                .getBytes(StandardCharsets.UTF_8));
        String response = ProviderHttp.call(NAME, () -> client.post()
                .uri(URI.create(settings.baseUrl() + "/oauth/v3/token"))
                .header(HttpHeaders.AUTHORIZATION, "Basic " + basic)
                .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                .accept(MediaType.APPLICATION_JSON)
                .body("grant_type=client_credentials")
                .exchange((req, res) -> ProviderHttp.body(NAME, res)));
        JsonNode json = JSON.readTree(response);
        String value = json.path("access_token").asString("");
        if (value.isBlank()) {
            throw new MessageProviderException("Fournisseur orange : jeton OAuth 2 absent de la réponse.");
        }
        token = value;
        tokenRenewal = now.plusSeconds(json.path("expires_in").asLong(0)).minus(TOKEN_MARGIN);
        return token;
    }

    private synchronized void forget(String rejected) {
        if (rejected.equals(token)) {
            token = null;
        }
    }
}
