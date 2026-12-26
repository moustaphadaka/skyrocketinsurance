package com.skyrocket.core.messaging.internal;

import com.skyrocket.core.messaging.MessageChannel;
import com.skyrocket.core.messaging.MessageProvider;
import com.skyrocket.core.messaging.MessageProviderException;
import com.skyrocket.core.messaging.MessageTemplates;
import java.net.URI;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * WhatsApp par l'API WhatsApp Business Cloud : un message à l'initiative de l'assureur est toujours un modèle
 * approuvé chez Meta, envoyé avec ses paramètres dans l'ordre déclaré et, s'il y a lieu, son bouton « copier le
 * code ». La référence du message est {@code messages[0].id}.
 */
public class WhatsAppCloudProvider implements MessageProvider {

    /** Réglages : adresse et version de l'API Graph, identifiant du numéro d'envoi, jeton d'accès. */
    public record Settings(String baseUrl, String apiVersion, String phoneNumberId, String accessToken) {

        public Settings {
            require(baseUrl, "base-url");
            require(apiVersion, "api-version");
            require(phoneNumberId, "phone-number-id");
            require(accessToken, "access-token");
            baseUrl = baseUrl.replaceAll("/+$", "");
        }

        private static void require(String value, String name) {
            if (value == null || value.isBlank()) {
                throw new IllegalStateException("skyrocket.messaging.whatsapp." + name + " est requis pour l'envoi par WhatsApp.");
            }
        }
    }

    private static final String NAME = "cloud";
    private static final JsonMapper JSON = JsonMapper.builder().build();

    private final RestClient client;
    private final Settings settings;
    private final MessageTemplates templates;
    private final URI messages;

    public WhatsAppCloudProvider(RestClient.Builder client, Settings settings, MessageTemplates templates) {
        this.client = client.build();
        this.settings = settings;
        this.templates = templates;
        this.messages = URI.create(settings.baseUrl() + "/" + settings.apiVersion() + "/" + settings.phoneNumberId()
                + "/messages");
    }

    @Override
    public String name() {
        return NAME;
    }

    @Override
    public MessageChannel channel() {
        return MessageChannel.WHATSAPP;
    }

    @Override
    public ProviderReceipt send(Delivery delivery) {
        if (delivery.template() == null || !templates.codes().contains(delivery.template())) {
            throw new MessageProviderException("WhatsApp n'envoie que des modèles approuvés : message sans modèle.", true);
        }
        MessageTemplates.WhatsApp approved = templates.template(delivery.template()).whatsapp();
        ObjectNode request = JSON.createObjectNode();
        request.put("messaging_product", "whatsapp");
        request.put("recipient_type", "individual");
        request.put("to", delivery.recipient().startsWith("+") ? delivery.recipient().substring(1) : delivery.recipient());
        request.put("type", "template");
        ObjectNode template = request.putObject("template");
        template.put("name", approved.name());
        template.putObject("language").put("code", templates.language(delivery.language()));
        ArrayNode components = template.putArray("components");
        ObjectNode body = components.addObject();
        body.put("type", "body");
        ArrayNode parameters = body.putArray("parameters");
        for (String name : approved.parameters()) {
            parameters.addObject().put("type", "text").put("text", value(delivery, name));
        }
        if (approved.copyCode() != null) {
            ObjectNode button = components.addObject();
            button.put("type", "button");
            button.put("sub_type", "copy_code");
            button.put("index", "0");
            button.putArray("parameters").addObject().put("type", "coupon_code")
                    .put("coupon_code", value(delivery, approved.copyCode()));
        }
        String response = ProviderHttp.call(NAME, () -> client.post()
                .uri(messages)
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + settings.accessToken())
                .contentType(MediaType.APPLICATION_JSON)
                .accept(MediaType.APPLICATION_JSON)
                .body(JSON.writeValueAsString(request))
                .exchange((req, res) -> ProviderHttp.body(NAME, res)));
        String reference = JSON.readTree(response).path("messages").path(0).path("id").asString("");
        return new ProviderReceipt(reference.isBlank() ? "cloud-" + delivery.messageId() : reference);
    }

    private static String value(Delivery delivery, String name) {
        String value = delivery.params().get(name);
        if (value == null) {
            throw new MessageProviderException("Modèle " + delivery.template() + " : paramètre « " + name
                    + " » absent (déjà expurgé ?).", true);
        }
        return value;
    }
}
