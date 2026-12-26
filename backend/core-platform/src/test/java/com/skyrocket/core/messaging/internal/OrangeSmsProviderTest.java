package com.skyrocket.core.messaging.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.skyrocket.core.messaging.MessageChannel;
import com.skyrocket.core.messaging.MessageProvider;
import com.skyrocket.core.messaging.MessageProviderException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Fournisseur SMS d'Orange contre un serveur local : jeton OAuth 2, envoi, erreurs. */
class OrangeSmsProviderTest {

    private static final String TOKEN = "/oauth/v3/token";
    private static final String OUTBOUND = "/smsmessaging/v1/outbound/tel%3A%2B2240000/requests";
    private static final LocalHttpServer.Response CREATED = new LocalHttpServer.Response(201, """
            {"outboundSMSMessageRequest":{"address":["tel:+224621000001"],"senderAddress":"tel:+2240000",
             "resourceURL":"https://api.orange.com/smsmessaging/v1/outbound/tel%3A%2B2240000/requests/req-42"}}""");

    private LocalHttpServer server;
    private MutableClock clock;
    private OrangeSmsProvider provider;

    @BeforeEach
    void start() throws Exception {
        server = new LocalHttpServer();
        clock = new MutableClock(Instant.parse("2026-12-26T10:00:00Z"));
        provider = new OrangeSmsProvider(RestClient.builder(), new OrangeSmsProvider.Settings(server.baseUrl(),
                "client-id", "client-secret", "2240000", "SkyRocket"), clock);
        server.respond(TOKEN, new LocalHttpServer.Response(200,
                "{\"token_type\":\"Bearer\",\"access_token\":\"tok-1\",\"expires_in\":3600}"));
        server.respond(OUTBOUND, CREATED);
    }

    @AfterEach
    void stop() {
        server.close();
    }

    private static MessageProvider.Delivery sms(String text) {
        return new MessageProvider.Delivery(UUID.randomUUID(), "+224621000001", text, null, null, Map.of());
    }

    @Test
    void obtient_un_jeton_puis_envoie_le_sms() {
        MessageProvider.ProviderReceipt receipt = provider.send(sms("Bonjour de SkyRocket"));

        assertThat(receipt.reference()).isEqualTo("req-42");
        assertThat(provider.name()).isEqualTo("orange");
        assertThat(provider.channel()).isEqualTo(MessageChannel.SMS);
        LocalHttpServer.Request token = server.requests(TOKEN).getFirst();
        assertThat(token.method()).isEqualTo("POST");
        assertThat(token.header("Authorization")).isEqualTo("Basic " + Base64.getEncoder()
                .encodeToString("client-id:client-secret".getBytes(StandardCharsets.UTF_8)));
        assertThat(token.body()).isEqualTo("grant_type=client_credentials");

        LocalHttpServer.Request send = server.requests("/smsmessaging").getFirst();
        assertThat(send.method()).isEqualTo("POST");
        assertThat(send.rawPath()).isEqualTo(OUTBOUND);
        assertThat(send.header("Authorization")).isEqualTo("Bearer tok-1");
        JsonNode request = JsonMapper.builder().build().readTree(send.body()).get("outboundSMSMessageRequest");
        assertThat(request.get("address").asString()).isEqualTo("tel:+224621000001");
        assertThat(request.get("senderAddress").asString()).isEqualTo("tel:+2240000");
        assertThat(request.get("senderName").asString()).isEqualTo("SkyRocket");
        assertThat(request.get("outboundSMSTextMessage").get("message").asString()).isEqualTo("Bonjour de SkyRocket");
    }

    @Test
    void reutilise_le_jeton_jusqu_a_son_expiration() {
        provider.send(sms("un"));
        provider.send(sms("deux"));
        assertThat(server.requests(TOKEN)).hasSize(1);

        clock.advance(Duration.ofSeconds(3_530));
        provider.send(sms("trois"));
        assertThat(server.requests(TOKEN)).as("pas plus tard qu'une minute avant l'expiration").hasSize(1);

        clock.advance(Duration.ofSeconds(20));
        provider.send(sms("quatre"));
        assertThat(server.requests(TOKEN)).hasSize(2);
    }

    @Test
    void une_erreur_5xx_est_un_echec_reprenable() {
        server.respond(OUTBOUND, new LocalHttpServer.Response(503, "{\"requestError\":{}}"));

        assertThatThrownBy(() -> provider.send(sms("panne")))
                .isInstanceOfSatisfying(MessageProviderException.class, error -> {
                    assertThat(error.permanent()).isFalse();
                    assertThat(error.getMessage()).contains("503");
                });
    }

    @Test
    void une_requete_refusee_est_un_echec_definitif() {
        server.respond(OUTBOUND, new LocalHttpServer.Response(400, "{\"requestError\":{\"serviceException\":{}}}"));

        assertThatThrownBy(() -> provider.send(sms("numéro invalide")))
                .isInstanceOfSatisfying(MessageProviderException.class,
                        error -> assertThat(error.permanent()).isTrue());
    }

    @Test
    void un_jeton_refuse_est_redemande_au_prochain_envoi() {
        server.respond(OUTBOUND, new LocalHttpServer.Response(401, "{}"), CREATED);

        assertThatThrownBy(() -> provider.send(sms("un")))
                .isInstanceOfSatisfying(MessageProviderException.class,
                        error -> assertThat(error.permanent()).isFalse());
        provider.send(sms("deux"));
        assertThat(server.requests(TOKEN)).hasSize(2);
    }
}
