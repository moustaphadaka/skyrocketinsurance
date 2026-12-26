package com.skyrocket.core.billing.internal;

import com.skyrocket.core.billing.PaymentNotifications;
import com.skyrocket.core.party.PhoneNumbers;
import java.util.List;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Téléphone du payeur simulé ({@code provider: simulator} seulement), hors de {@code /api/} et des contrats : liste des
 * demandes reçues par un numéro, confirmation ou refus. La notification signée passe par le même chemin que celle de
 * l'opérateur ; {@code notify=false} la perd, pour éprouver l'interrogation de secours.
 */
@RestController
public class DevPaymentsController {

    private final SimulatorGateway simulator;
    private final PaymentNotifications notifications;

    public DevPaymentsController(SimulatorGateway simulator, PaymentNotifications notifications) {
        this.simulator = simulator;
        this.notifications = notifications;
    }

    @GetMapping(path = "/dev/payments", produces = MediaType.APPLICATION_JSON_VALUE)
    List<SimulatorGateway.SimulatedPayment> received(@RequestParam String phone) {
        return simulator.forPhone(PhoneNumbers.normalize(phone, PhoneNumbers.DEFAULT_COUNTRY).orElse(phone));
    }

    @PostMapping(path = "/dev/payments/{reference}/confirmation", produces = MediaType.APPLICATION_JSON_VALUE)
    SimulatorGateway.SimulatedPayment confirm(@PathVariable String reference,
            @RequestParam(defaultValue = "true") boolean notify) {
        deliver(simulator.confirm(reference), notify);
        return simulator.payment(reference).orElseThrow();
    }

    @PostMapping(path = "/dev/payments/{reference}/failure", produces = MediaType.APPLICATION_JSON_VALUE)
    SimulatorGateway.SimulatedPayment fail(@PathVariable String reference,
            @RequestParam(defaultValue = "true") boolean notify, @RequestParam(required = false) String reason) {
        deliver(simulator.fail(reference, reason), notify);
        return simulator.payment(reference).orElseThrow();
    }

    private void deliver(SimulatorGateway.SignedNotification notification, boolean notify) {
        if (notify) {
            java.util.Map<String, String> headers = new java.util.TreeMap<>(String.CASE_INSENSITIVE_ORDER);
            headers.putAll(notification.headers());
            notifications.receive(simulator.provider(), headers,
                    notification.body().getBytes(java.nio.charset.StandardCharsets.UTF_8));
        }
    }
}
