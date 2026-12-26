package com.skyrocket.core.messaging.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.skyrocket.core.messaging.MessageChannel;
import com.skyrocket.core.messaging.MessageProvider;
import com.skyrocket.core.messaging.MessageProviderException;
import com.skyrocket.core.messaging.MessageTemplates;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Fournisseur WhatsApp Business Cloud contre un serveur local : modèle approuvé et ses paramètres. */
class WhatsAppCloudProviderTest {

    private static final String MESSAGES = "/v23.0/1234567890/messages";

    private LocalHttpServer server;
    private WhatsAppCloudProvider provider;

    @BeforeEach
    void start() throws Exception {
        server = new LocalHttpServer();
        provider = new WhatsAppCloudProvider(RestClient.builder(), new WhatsAppCloudProvider.Settings(server.baseUrl(),
                "v23.0", "1234567890", "wa-token"), MessageTemplates.load());
        server.respond(MESSAGES, new LocalHttpServer.Response(200, """
                {"messaging_product":"whatsapp","contacts":[{"input":"224621000001","wa_id":"224621000001"}],
                 "messages":[{"id":"wamid.HBgMMjI0NjIx"}]}"""));
    }

    @AfterEach
    void stop() {
        server.close();
    }

    @Test
    void envoie_le_modele_whatsapp_avec_ses_parametres() {
        MessageProvider.ProviderReceipt receipt = provider.send(new MessageProvider.Delivery(UUID.randomUUID(),
                "+224621000001", "texte rendu", "QUOTE_ACCEPTANCE_CODE", "en", Map.of("code", "482913",
                        "reference", "DEV-2026-000042", "total", "165,000", "currency", "GNF", "minutes", "10")));

        assertThat(receipt.reference()).isEqualTo("wamid.HBgMMjI0NjIx");
        assertThat(provider.name()).isEqualTo("cloud");
        assertThat(provider.channel()).isEqualTo(MessageChannel.WHATSAPP);
        LocalHttpServer.Request request = server.requests(MESSAGES).getFirst();
        assertThat(request.method()).isEqualTo("POST");
        assertThat(request.header("Authorization")).isEqualTo("Bearer wa-token");
        JsonNode body = JsonMapper.builder().build().readTree(request.body());
        assertThat(body.get("messaging_product").asString()).isEqualTo("whatsapp");
        assertThat(body.get("to").asString()).isEqualTo("224621000001");
        assertThat(body.get("type").asString()).isEqualTo("template");
        JsonNode template = body.get("template");
        assertThat(template.get("name").asString()).isEqualTo("quote_acceptance_code");
        assertThat(template.get("language").get("code").asString()).isEqualTo("en");
        JsonNode components = template.get("components");
        assertThat(components.get(0).get("type").asString()).isEqualTo("body");
        assertThat(components.get(0).get("parameters").valueStream().map(p -> p.get("text").asString()).toList())
                .containsExactly("482913", "DEV-2026-000042", "165,000", "GNF", "10");
        assertThat(components.get(1).get("type").asString()).isEqualTo("button");
        assertThat(components.get(1).get("sub_type").asString()).isEqualTo("copy_code");
        assertThat(components.get(1).get("index").asString()).isEqualTo("0");
        assertThat(components.get(1).get("parameters").get(0).get("coupon_code").asString()).isEqualTo("482913");
    }

    @Test
    void un_message_sans_modele_est_refuse_definitivement() {
        assertThatThrownBy(() -> provider.send(new MessageProvider.Delivery(UUID.randomUUID(), "+224621000001",
                        "texte libre", null, null, Map.of())))
                .isInstanceOfSatisfying(MessageProviderException.class,
                        error -> assertThat(error.permanent()).isTrue());
        assertThat(server.requests(MESSAGES)).isEmpty();
    }

    @Test
    void une_erreur_du_fournisseur_est_reprenable_sauf_requete_invalide() {
        server.respond(MESSAGES, new LocalHttpServer.Response(500, "{\"error\":{\"code\":1}}"));
        MessageProvider.Delivery delivery = new MessageProvider.Delivery(UUID.randomUUID(), "+224621000001", "t",
                "PAYMENT_CONFIRMED", "fr", Map.of("amount", "1", "currency", "GNF", "reference", "DEV-1"));
        assertThatThrownBy(() -> provider.send(delivery)).isInstanceOfSatisfying(MessageProviderException.class,
                error -> assertThat(error.permanent()).isFalse());

        server.respond(MESSAGES, new LocalHttpServer.Response(400, "{\"error\":{\"code\":132001}}"));
        assertThatThrownBy(() -> provider.send(delivery)).isInstanceOfSatisfying(MessageProviderException.class,
                error -> assertThat(error.permanent()).isTrue());
    }
}
