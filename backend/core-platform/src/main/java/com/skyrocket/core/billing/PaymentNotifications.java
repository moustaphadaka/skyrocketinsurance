package com.skyrocket.core.billing;

import com.skyrocket.core.audit.AuditRecord;
import com.skyrocket.core.audit.AuditTrail;
import com.skyrocket.core.common.security.Actor;
import com.skyrocket.core.common.tenancy.TenantContext;
import com.skyrocket.core.task.OpenTask;
import com.skyrocket.core.task.TaskKind;
import com.skyrocket.core.task.Tasks;
import com.skyrocket.kernel.error.BusinessException;
import com.skyrocket.kernel.error.ErrorCode;
import com.skyrocket.kernel.error.LocalizedMessage;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Réponses de l'opérateur (§5.4) : notification signée ou résultat d'interrogation, appliqués une seule fois par
 * {@code eventId}, sous verrou de la demande (une notification et une interrogation simultanées ne confirment qu'une
 * fois). Une référence inconnue est gardée comme orpheline. Double paiement, confirmation tardive et montant différent
 * ouvrent une anomalie : tâche {@code PAYMENT_ANOMALY} de l'administrateur et fait {@code payment.anomaly}.
 */
@Service
public class PaymentNotifications {

    /** Effet d'une réponse : appliquée, déjà reçue, sans effet (demande close) ou orpheline. */
    public enum Outcome {
        APPLIED,
        DUPLICATE,
        IGNORED,
        ORPHAN
    }

    static final String DOUBLE_PAYMENT = "DOUBLE_PAYMENT";
    static final String LATE_CONFIRMATION = "LATE_CONFIRMATION";
    static final String AMOUNT_MISMATCH = "AMOUNT_MISMATCH";
    private static final Logger LOG = LoggerFactory.getLogger(PaymentNotifications.class);

    private final PaymentRequestRepository requests;
    private final MobileMoneyGateway gateway;
    private final AuditTrail audit;
    private final Tasks tasks;
    private final TransactionTemplate transactions;
    private final ApplicationEventPublisher events;
    private final PaymentSubjects subjects;

    PaymentNotifications(PaymentRequestRepository requests, MobileMoneyGateway gateway, AuditTrail audit, Tasks tasks,
            PlatformTransactionManager transactionManager, ApplicationEventPublisher events, PaymentSubjects subjects) {
        this.requests = requests;
        this.gateway = gateway;
        this.audit = audit;
        this.tasks = tasks;
        this.transactions = new TransactionTemplate(transactionManager);
        this.events = events;
        this.subjects = subjects;
    }

    /** Notification reçue sur {@code /webhooks/payments/{provider}} : signature vérifiée par la passerelle. */
    public Outcome receive(String provider, Map<String, String> headers, byte[] body) {
        if (!gateway.provider().equals(provider)) {
            throw new BusinessException(ErrorCode.RESOURCE_NOT_FOUND, LocalizedMessage.of(
                    "Fournisseur de paiement inconnu : " + provider + ".", "Unknown payment provider: " + provider + "."));
        }
        return apply(gateway.parse(headers, body));
    }

    /** Applique une réponse de l'opérateur, hors de tout locataire de requête (notification ou planificateur). */
    public Outcome apply(PaymentNotification notification) {
        Optional<PaymentRequestRepository.Lookup> lookup = requests.lookup(notification.reference());
        if (lookup.isEmpty()) {
            requests.insertOrphan(notification);
            LOG.warn("Notification {} de {} pour une référence inconnue ({}) : gardée comme orpheline",
                    notification.eventId(), notification.provider(), notification.reference());
            return Outcome.ORPHAN;
        }
        return TenantContext.callAs(lookup.get().tenantId(), () -> transactions.execute(status -> {
            PaymentRequest locked = requests.findForUpdate(lookup.get().requestId()).orElseThrow();
            return applyLocked(locked, notification);
        }));
    }

    /** Applique une réponse à une demande déjà verrouillée, dans la transaction et le locataire courants. */
    Outcome applyLocked(PaymentRequest request, PaymentNotification notification) {
        if (!requests.recordEvent(request, notification)) {
            return Outcome.DUPLICATE;
        }
        Instant now = now();
        Actor system = PaymentService.systemActor(request.provider());
        if ("FAILED".equals(notification.status())) {
            if (!request.status().open()) {
                return Outcome.IGNORED;
            }
            String reason = notification.reason() == null ? "Refusé par l'opérateur" : truncate(notification.reason());
            PaymentRequest failed = save(request.failed(now, reason), request);
            record("payment.failed", failed, system, Map.of("reason", reason, "source", notification.source()));
            return Outcome.APPLIED;
        }
        if (notification.amount() == null || notification.amount().compareTo(request.amount()) != 0
                || !request.currency().equals(notification.currency())) {
            Map<String, Object> details = new LinkedHashMap<>();
            details.put("expected", request.amount().toPlainString() + " " + request.currency());
            details.put("received", (notification.amount() == null ? "?" : notification.amount().toPlainString()) + " "
                    + notification.currency());
            details.put("transactionId", String.valueOf(notification.transactionId()));
            anomaly(save(request.withAnomaly(AMOUNT_MISMATCH), request), AMOUNT_MISMATCH, details, system);
            return Outcome.APPLIED;
        }
        if (request.status() == PaymentStatus.CONFIRMED) {
            if (Objects.equals(request.transactionId(), notification.transactionId())) {
                return Outcome.DUPLICATE;
            }
            anomaly(save(request.withAnomaly(DOUBLE_PAYMENT), request), DOUBLE_PAYMENT,
                    Map.of("transactionId", String.valueOf(notification.transactionId()),
                            "firstTransactionId", request.transactionId()), system);
            return Outcome.APPLIED;
        }
        Instant occurred = notification.occurredAt() == null || notification.occurredAt().isAfter(now)
                ? now
                : notification.occurredAt().truncatedTo(ChronoUnit.MICROS);
        boolean otherPaid = requests.listBySubject(request.subjectType(), request.subjectId()).stream()
                .anyMatch(other -> !other.id().equals(request.id()) && other.status() == PaymentStatus.CONFIRMED);
        boolean late = !request.status().open() || occurred.isAfter(request.expiresAt());
        String kind = otherPaid ? DOUBLE_PAYMENT : late ? LATE_CONFIRMATION : null;
        PaymentRequest confirmed = request.confirmed(occurred, notification.transactionId());
        PaymentRequest saved = save(kind == null ? confirmed : confirmed.withAnomaly(kind), request);
        Map<String, Object> details = new LinkedHashMap<>();
        details.put("transactionId", notification.transactionId());
        details.put("amount", saved.amount().toPlainString());
        details.put("currency", saved.currency());
        details.put("source", notification.source());
        record("payment.confirmed", saved, system, details);
        events.publishEvent(PaymentConfirmed.of(saved));
        if (kind != null) {
            anomaly(saved, kind, Map.of("previousStatus", request.status().name(), "transactionId",
                    String.valueOf(notification.transactionId())), system);
        }
        return Outcome.APPLIED;
    }

    /** Applique le statut lu chez l'opérateur sur une demande verrouillée ; une demande échue sans paiement expire. */
    void applyStatus(PaymentRequest request, GatewayStatus status, Instant now) {
        switch (status.state()) {
            case "SUCCESS", "FAILED" -> applyLocked(request, new PaymentNotification(request.provider(),
                    "poll:" + request.reference() + ":" + status.state(), request.reference(), status.transactionId(),
                    status.state(), status.amount(), status.currency(), status.occurredAt(), status.reason(), "POLL",
                    null));
            default -> {
                if (request.status().open() && now.isAfter(request.expiresAt())) {
                    expireLocked(request, now);
                }
            }
        }
        requests.checked(request, now);
    }

    /** Fait expirer une demande verrouillée échue ; l'opérateur la retire du téléphone s'il le peut. */
    void expireLocked(PaymentRequest request, Instant now) {
        try {
            gateway.cancel(request.reference());
        } catch (PaymentGatewayException failure) {
            LOG.warn("Demande de paiement {} échue : retrait chez {} impossible", request.reference(),
                    request.provider(), failure);
        }
        PaymentRequest expired = save(request.expired(now), request);
        record("payment.expired", expired, PaymentService.systemActor(request.provider()), Map.of());
    }

    private void anomaly(PaymentRequest request, String kind, Map<String, Object> details, Actor system) {
        LocalizedMessage label = switch (kind) {
            case DOUBLE_PAYMENT -> LocalizedMessage.of("double paiement", "double payment");
            case LATE_CONFIRMATION -> LocalizedMessage.of("paiement confirmé après clôture",
                    "payment confirmed after closing");
            default -> LocalizedMessage.of("montant différent", "different amount");
        };
        tasks.open(new OpenTask(
                TaskKind.PAYMENT_ANOMALY,
                LocalizedMessage.of(
                        "Anomalie de paiement (" + label.fr() + ") : " + request.reference() + ", "
                                + PaymentSubjects.label(request).fr(),
                        "Payment anomaly (" + label.en() + "): " + request.reference() + ", "
                                + PaymentSubjects.label(request).en()),
                PaymentService.OBJECT_TYPE,
                request.id(),
                request.reference(),
                subjects.link(request),
                "TENANT_ADMIN",
                null,
                Set.of(),
                Set.of()), system);
        Map<String, Object> all = new LinkedHashMap<>(details);
        all.put("kind", kind);
        record("payment.anomaly", request, system, all);
        LOG.warn("Anomalie de paiement {} sur {} ({})", kind, request.reference(), request.subjectLabel());
    }

    private PaymentRequest save(PaymentRequest changed, PaymentRequest current) {
        try {
            return requests.update(changed, current.version());
        } catch (OptimisticLockingFailureException concurrent) {
            throw new IllegalStateException("Demande " + current.reference() + " modifiée sous verrou", concurrent);
        }
    }

    private void record(String action, PaymentRequest request, Actor actor, Map<String, Object> details) {
        audit.record(new AuditRecord(action, PaymentService.OBJECT_TYPE, request.id(), request.reference(), actor,
                details));
    }

    private static String truncate(String text) {
        return text.length() <= 500 ? text : text.substring(0, 500);
    }

    private static Instant now() {
        return Instant.now().truncatedTo(ChronoUnit.MICROS);
    }
}
