package com.skyrocket.core.billing;

import java.util.Map;
import java.util.TreeMap;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

/**
 * Notifications de l'opérateur de paiement, hors de {@code /api/} et des contrats : authentifiées par leur signature
 * (401 sinon), 204 dans tous les autres cas — y compris un rejeu ou une référence inconnue — pour que l'opérateur
 * cesse de réessayer.
 */
@RestController
class PaymentWebhookController {

    private final PaymentNotifications notifications;

    PaymentWebhookController(PaymentNotifications notifications) {
        this.notifications = notifications;
    }

    @PostMapping("/webhooks/payments/{provider}")
    ResponseEntity<Void> receive(@PathVariable String provider, @RequestHeader HttpHeaders headers,
            @RequestBody(required = false) byte[] body) {
        Map<String, String> flat = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        headers.forEach((name, values) -> flat.put(name, values.isEmpty() ? null : values.getFirst()));
        notifications.receive(provider, flat, body == null ? new byte[0] : body);
        return ResponseEntity.noContent().build();
    }
}
