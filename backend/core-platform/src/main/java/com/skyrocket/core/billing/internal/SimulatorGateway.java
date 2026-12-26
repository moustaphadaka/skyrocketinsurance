package com.skyrocket.core.billing.internal;

import com.skyrocket.core.billing.GatewayRequest;
import com.skyrocket.core.billing.GatewayStatus;
import com.skyrocket.core.billing.MobileMoneyGateway;
import com.skyrocket.core.billing.NotificationSignature;
import com.skyrocket.core.billing.PaymentGatewayException;
import com.skyrocket.core.billing.PaymentNotification;
import com.skyrocket.core.billing.PaymentProperties;
import com.skyrocket.kernel.error.BusinessException;
import com.skyrocket.kernel.error.ErrorCode;
import com.skyrocket.kernel.error.FieldViolation;
import com.skyrocket.kernel.error.LocalizedMessage;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.time.temporal.ChronoUnit;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Simulateur de l'opérateur mobile money, pour le développement et les tests (jamais en production) : garde les
 * demandes en mémoire ; le payeur simulé confirme ou refuse depuis {@code /dev/payments}, et le simulateur signe la
 * notification comme le ferait l'opérateur (secret {@code skyrocket.payments.simulator.webhook-secret}). Une panne se
 * simule.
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

    /** Notification signée, prête à être remise sur {@code POST /webhooks/payments/simulator}. */
    public record SignedNotification(Map<String, String> headers, String body) {}

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final Logger LOG = LoggerFactory.getLogger(SimulatorGateway.class);

    private final Map<String, SimulatedPayment> payments = new ConcurrentHashMap<>();
    private final PaymentProperties properties;
    private final SecureRandom random = new SecureRandom();
    private volatile boolean outage;

    public SimulatorGateway(PaymentProperties properties) {
        this.properties = properties;
    }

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

    @Override
    public PaymentNotification parse(Map<String, String> headers, byte[] body) {
        String secret = properties.simulator().webhookSecret();
        if (secret == null || secret.isBlank()) {
            LOG.warn("Notification du simulateur refusée : skyrocket.payments.simulator.webhook-secret est vide");
        }
        if (!NotificationSignature.verify(secret, headers.get(NotificationSignature.TIMESTAMP_HEADER),
                headers.get(NotificationSignature.SIGNATURE_HEADER), body, Instant.now(),
                properties.notificationTolerance())) {
            throw new BusinessException(ErrorCode.AUTHENTICATION_REQUIRED, LocalizedMessage.of(
                    "Notification refusée : signature ou horodatage invalides.",
                    "Notification refused: invalid signature or timestamp."));
        }
        String payload = new String(body, StandardCharsets.UTF_8);
        try {
            JsonNode node = JSON.readTree(payload);
            String eventId = text(node, "eventId");
            String reference = text(node, "reference");
            String status = text(node, "status");
            if (eventId == null || reference == null || !("SUCCESS".equals(status) || "FAILED".equals(status))) {
                throw malformed();
            }
            BigDecimal amount = node.path("amount").isNumber() ? node.path("amount").decimalValue() : null;
            String occurred = text(node, "occurredAt");
            return new PaymentNotification(provider(), eventId, reference, text(node, "transactionId"), status, amount,
                    text(node, "currency"), occurred == null ? null : Instant.parse(occurred), text(node, "reason"),
                    "NOTIFICATION", payload);
        } catch (JacksonException | DateTimeParseException e) {
            throw malformed();
        }
    }

    /** Le payeur simulé valide la demande sur son téléphone : notification {@code SUCCESS} signée. */
    public SignedNotification confirm(String reference) {
        SimulatedPayment paid = answer(reference, "SUCCESS", "OM" + digits(12), null);
        return signed(paid);
    }

    /** Le payeur simulé refuse (ou n'a pas le solde) : notification {@code FAILED} signée. */
    public SignedNotification fail(String reference, String reason) {
        SimulatedPayment failed = answer(reference, "FAILED", null, reason == null ? "Refusé par le payeur" : reason);
        return signed(failed);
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

    private SimulatedPayment answer(String reference, String state, String transaction, String reason) {
        SimulatedPayment current = payments.get(reference);
        if (current == null) {
            throw new BusinessException(ErrorCode.RESOURCE_NOT_FOUND, LocalizedMessage.of(
                    "Demande " + reference + " inconnue du simulateur.", "Request " + reference + " unknown to the simulator."));
        }
        if (!current.state().equals("PENDING")) {
            throw new BusinessException(ErrorCode.INVALID_STATE_TRANSITION, LocalizedMessage.of(
                    "La demande " + reference + " n'est plus en attente sur le téléphone (" + current.state() + ").",
                    "Request " + reference + " is no longer pending on the phone (" + current.state() + ")."));
        }
        SimulatedPayment answered = current.to(state, transaction, reason, Instant.now().truncatedTo(ChronoUnit.SECONDS));
        payments.put(reference, answered);
        return answered;
    }

    private SignedNotification signed(SimulatedPayment payment) {
        Map<String, Object> event = new LinkedHashMap<>();
        event.put("eventId", "sim-" + UUID.randomUUID());
        event.put("reference", payment.reference());
        event.put("transactionId", payment.transactionId());
        event.put("status", payment.state());
        event.put("amount", payment.amount());
        event.put("currency", payment.currency());
        event.put("occurredAt", payment.updatedAt().toString());
        event.put("reason", payment.reason());
        String body = JSON.writeValueAsString(event);
        long timestamp = Instant.now().getEpochSecond();
        String secret = properties.simulator().webhookSecret();
        return new SignedNotification(Map.of(
                        NotificationSignature.TIMESTAMP_HEADER, Long.toString(timestamp),
                        NotificationSignature.SIGNATURE_HEADER,
                        NotificationSignature.sign(secret == null ? "" : secret, timestamp, body)),
                body);
    }

    private String digits(int count) {
        StringBuilder digits = new StringBuilder();
        for (int i = 0; i < count; i++) {
            digits.append(random.nextInt(10));
        }
        return digits.toString();
    }

    private static String text(JsonNode node, String field) {
        JsonNode value = node.path(field);
        return value.isString() && !value.asString().isBlank() ? value.asString() : null;
    }

    private static BusinessException malformed() {
        return new BusinessException(ErrorCode.VALIDATION_FAILED, LocalizedMessage.of(
                        "Notification mal formée : eventId, reference et status (SUCCESS ou FAILED) sont obligatoires.",
                        "Malformed notification: eventId, reference and status (SUCCESS or FAILED) are required."),
                List.of(new FieldViolation("/", "INVALID_FORMAT", LocalizedMessage.of(
                        "Corps de notification invalide.", "Invalid notification body."))),
                List.of());
    }

    private void requireUp() {
        if (outage) {
            throw new PaymentGatewayException("passerelle Orange Money indisponible (panne simulée)");
        }
    }
}
