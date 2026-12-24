package com.skyrocket.core.billing;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/**
 * Demande de paiement d'une échéance d'un objet (au P0, un devis prêt à émettre) : montant et devise figés à la
 * demande, téléphone du payeur, compte marchand crédité, état et horodatages de l'opérateur.
 */
public record PaymentRequest(
        UUID id,
        String reference,
        String subjectType,
        UUID subjectId,
        String subjectLabel,
        String method,
        String provider,
        BigDecimal amount,
        String currency,
        int instalment,
        int instalments,
        String payerPhone,
        MerchantAccount merchant,
        PaymentStatus status,
        Instant createdAt,
        String createdBy,
        Instant expiresAt,
        Instant notifiedAt,
        Instant confirmedAt,
        String transactionId,
        Instant failedAt,
        String failureReason,
        Instant cancelledAt,
        String cancelledBy,
        Instant expiredAt,
        String anomaly,
        Instant lastCheckedAt,
        Instant updatedAt,
        long version) {

    /** État à l'instant donné : une demande active dont l'échéance est passée se lit {@code EXPIRED}. */
    public PaymentStatus effectiveStatus(Instant now) {
        return status.open() && now.isAfter(expiresAt) ? PaymentStatus.EXPIRED : status;
    }

    PaymentRequest pending(Instant at) {
        return with(PaymentStatus.PENDING, at, confirmedAt, transactionId, failedAt, failureReason, cancelledAt,
                cancelledBy, expiredAt, anomaly);
    }

    PaymentRequest failed(Instant at, String reason) {
        return with(PaymentStatus.FAILED, notifiedAt, confirmedAt, transactionId, at, reason, cancelledAt, cancelledBy,
                expiredAt, anomaly);
    }

    PaymentRequest cancelled(Instant at, String by) {
        return with(PaymentStatus.CANCELLED, notifiedAt, confirmedAt, transactionId, failedAt, failureReason, at, by,
                expiredAt, anomaly);
    }

    PaymentRequest expired(Instant at) {
        return with(PaymentStatus.EXPIRED, notifiedAt, confirmedAt, transactionId, failedAt, failureReason, cancelledAt,
                cancelledBy, at, anomaly);
    }

    PaymentRequest confirmed(Instant at, String transaction) {
        return with(PaymentStatus.CONFIRMED, notifiedAt, at, transaction, failedAt, failureReason, cancelledAt,
                cancelledBy, expiredAt, anomaly);
    }

    PaymentRequest withAnomaly(String kind) {
        return with(status, notifiedAt, confirmedAt, transactionId, failedAt, failureReason, cancelledAt, cancelledBy,
                expiredAt, kind);
    }

    private PaymentRequest with(PaymentStatus newStatus, Instant notified, Instant confirmed, String transaction,
            Instant failed, String reason, Instant cancelled, String cancelledByUser, Instant expired, String kind) {
        return new PaymentRequest(id, reference, subjectType, subjectId, subjectLabel, method, provider, amount,
                currency, instalment, instalments, payerPhone, merchant, newStatus, createdAt, createdBy, expiresAt,
                notified, confirmed, transaction, failed, reason, cancelled, cancelledByUser, expired, kind,
                lastCheckedAt, updatedAt, version);
    }
}
