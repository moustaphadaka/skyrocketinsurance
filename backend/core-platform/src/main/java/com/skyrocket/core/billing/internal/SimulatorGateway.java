package com.skyrocket.core.billing.internal;

import com.skyrocket.core.billing.GatewayRequest;
import com.skyrocket.core.billing.GatewayStatus;
import com.skyrocket.core.billing.MobileMoneyGateway;
import com.skyrocket.core.billing.PaymentGatewayException;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Simulateur de l'opérateur mobile money, pour le développement et les tests (jamais en production) : garde les
 * demandes en mémoire, et le payeur simulé confirme ou refuse depuis {@code /dev/payments}. Une panne se simule.
 */
public class SimulatorGateway implements MobileMoneyGateway {

    /** Demande vue par le simulateur ; {@code state} : PENDING, SUCCESS, FAILED ou CANCELLED. */
    public record SimulatedPayment(
            String reference,
            String phone,
            BigDecimal amount,
            String currency,
            String merchant,
            String description,
            String state,
            String transactionId,
            String reason,
            Instant createdAt,
            Instant updatedAt) {

        SimulatedPayment to(String newState, String transaction, String why, Instant at) {
            return new SimulatedPayment(reference, phone, amount, currency, merchant, description, newState,
                    transaction, why, createdAt, at);
        }
    }

    private final Map<String, SimulatedPayment> payments = new ConcurrentHashMap<>();
    private volatile boolean outage;

    @Override
    public String provider() {
        return "simulator";
    }

    @Override
    public void request(GatewayRequest request) {
        requireUp();
        Instant now = Instant.now();
        payments.put(request.reference(), new SimulatedPayment(request.reference(), request.payerPhone(),
                request.amount(), request.currency(), request.merchant().holderName(), request.description(), "PENDING",
                null, null, now, now));
    }

    @Override
    public GatewayStatus status(String reference) {
        requireUp();
        SimulatedPayment payment = payments.get(reference);
        if (payment == null || payment.state().equals("CANCELLED")) {
            return GatewayStatus.unknown();
        }
        return switch (payment.state()) {
            case "SUCCESS" -> new GatewayStatus("SUCCESS", payment.transactionId(), payment.amount(),
                    payment.currency(), payment.updatedAt(), null);
            case "FAILED" -> new GatewayStatus("FAILED", null, payment.amount(), payment.currency(),
                    payment.updatedAt(), payment.reason());
            default -> GatewayStatus.pending();
        };
    }

    @Override
    public void cancel(String reference) {
        requireUp();
        payments.computeIfPresent(reference, (key, payment) -> payment.state().equals("PENDING")
                ? payment.to("CANCELLED", null, null, Instant.now())
                : payment);
    }

    /** Simule une panne de l'opérateur (ou son retour). */
    public void simulateOutage(boolean down) {
        outage = down;
    }

    public Optional<SimulatedPayment> payment(String reference) {
        return Optional.ofNullable(payments.get(reference));
    }

    /** Demandes reçues par un téléphone, les plus récentes d'abord. */
    public List<SimulatedPayment> forPhone(String phone) {
        return payments.values().stream()
                .filter(payment -> payment.phone().equals(phone))
                .sorted(Comparator.comparing(SimulatedPayment::createdAt).reversed())
                .toList();
    }

    private void requireUp() {
        if (outage) {
            throw new PaymentGatewayException("passerelle Orange Money indisponible (panne simulée)");
        }
    }
}
