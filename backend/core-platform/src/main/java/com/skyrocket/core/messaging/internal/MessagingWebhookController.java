package com.skyrocket.core.messaging.internal;

import com.skyrocket.core.messaging.MessageStatus;
import com.skyrocket.core.messaging.MessagingProperties;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.HexFormat;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Accusés de réception des fournisseurs, hors de {@code /api/} et des contrats. WhatsApp : vérification de l'adresse
 * par le jeton de vérification, accusés signés {@code X-Hub-Signature-256} (HMAC-SHA256 du corps brut sous le secret
 * d'application, 401 sinon). Orange : adresse portant un jeton secret (404 sinon). Un canal sans secret configuré
 * répond 404.
 */
@RestController
public class MessagingWebhookController {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private final MessagingProperties properties;
    private final MessageStatusUpdates updates;

    public MessagingWebhookController(MessagingProperties properties, MessageStatusUpdates updates) {
        this.properties = properties;
        this.updates = updates;
    }

    @GetMapping("/webhooks/messaging/whatsapp")
    ResponseEntity<String> verify(@RequestParam(name = "hub.mode", required = false) String mode,
            @RequestParam(name = "hub.verify_token", required = false) String token,
            @RequestParam(name = "hub.challenge", required = false) String challenge) {
        String expected = properties.whatsapp().verifyToken();
        if (blank(expected)) {
            return ResponseEntity.notFound().build();
        }
        if (!"subscribe".equals(mode) || token == null || challenge == null || !same(expected, token)) {
            return ResponseEntity.status(403).build();
        }
        return ResponseEntity.ok().contentType(MediaType.TEXT_PLAIN).body(challenge);
    }

    @PostMapping("/webhooks/messaging/whatsapp")
    ResponseEntity<Void> whatsapp(@RequestHeader(name = "X-Hub-Signature-256", required = false) String signature,
            @RequestBody(required = false) byte[] body) {
        String secret = properties.whatsapp().appSecret();
        if (blank(secret)) {
            return ResponseEntity.notFound().build();
        }
        byte[] raw = body == null ? new byte[0] : body;
        if (signature == null || !same("sha256=" + hmac(secret, raw), signature)) {
            return ResponseEntity.status(401).build();
        }
        JsonNode root;
        try {
            root = JSON.readTree(raw);
        } catch (JacksonException malformed) {
            return ResponseEntity.badRequest().build();
        }
        for (JsonNode entry : root.path("entry")) {
            for (JsonNode change : entry.path("changes")) {
                for (JsonNode status : change.path("value").path("statuses")) {
                    MessageStatus next = switch (status.path("status").asString("")) {
                        case "delivered" -> MessageStatus.DELIVERED;
                        case "read" -> MessageStatus.READ;
                        case "failed" -> MessageStatus.FAILED;
                        default -> null;
                    };
                    String reference = status.path("id").asString("");
                    if (next != null && !reference.isBlank()) {
                        JsonNode error = status.path("errors").path(0);
                        String detail = error.isMissingNode() ? null
                                : "WhatsApp " + error.path("code").asString("") + " : " + error.path("title").asString("");
                        updates.apply("cloud", reference, next, at(status.path("timestamp").asLong(0)), detail);
                    }
                }
            }
        }
        return ResponseEntity.ok().build();
    }

    @PostMapping("/webhooks/messaging/orange-sms/{token}")
    ResponseEntity<Void> orange(@PathVariable String token, @RequestBody(required = false) byte[] body) {
        String expected = properties.orange().webhookToken();
        if (blank(expected) || !same(expected, token)) {
            return ResponseEntity.notFound().build();
        }
        JsonNode notification;
        try {
            notification = JSON.readTree(body == null ? new byte[0] : body).path("deliveryInfoNotification");
        } catch (JacksonException malformed) {
            return ResponseEntity.badRequest().build();
        }
        JsonNode info = notification.path("deliveryInfo");
        String deliveryStatus = info.path("deliveryStatus").asString("");
        MessageStatus next = switch (deliveryStatus) {
            case "DeliveredToTerminal" -> MessageStatus.DELIVERED;
            case "DeliveryImpossible" -> MessageStatus.FAILED;
            default -> null;
        };
        String reference = reference(notification);
        if (next != null && !reference.isBlank()) {
            updates.apply("orange", reference, next, Instant.now().truncatedTo(ChronoUnit.MICROS),
                    next == MessageStatus.FAILED ? "Orange : " + deliveryStatus : null);
        }
        return ResponseEntity.noContent().build();
    }

    /** Référence de l'envoi : fin de la {@code resourceURL}, à défaut l'identifiant du message ou {@code callbackData}. */
    private static String reference(JsonNode notification) {
        String resource = notification.path("resourceURL").asString(
                notification.path("deliveryInfo").path("resourceURL").asString(""));
        if (!resource.isBlank()) {
            return resource.substring(resource.lastIndexOf('/') + 1);
        }
        String messageId = notification.path("deliveryInfo").path("messageId").asString("");
        return messageId.isBlank() ? notification.path("callbackData").asString("") : messageId;
    }

    private static Instant at(long epochSeconds) {
        return epochSeconds > 0 ? Instant.ofEpochSecond(epochSeconds) : Instant.now().truncatedTo(ChronoUnit.MICROS);
    }

    private static String hmac(String secret, byte[] body) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            return HexFormat.of().formatHex(mac.doFinal(body));
        } catch (GeneralSecurityException impossible) {
            throw new IllegalStateException(impossible);
        }
    }

    private static boolean same(String expected, String given) {
        return MessageDigest.isEqual(expected.getBytes(StandardCharsets.UTF_8), given.getBytes(StandardCharsets.UTF_8));
    }

    private static boolean blank(String value) {
        return value == null || value.isBlank();
    }
}
