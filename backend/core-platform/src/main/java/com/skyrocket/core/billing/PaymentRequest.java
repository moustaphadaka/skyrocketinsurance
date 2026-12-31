package com.skyrocket.core.billing;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/**
 * Demande de paiement d'une échéance d'un objet (au P0, un devis prêt à émettre) : montant et devise figés à la
 * demande, moyen, téléphone du payeur (Orange Money), compte crédité, détails des moyens hors ligne, état et
 * horodatages. Seul Orange Money a une échéance ({@code expiresAt}) ; les espèces naissent confirmées, le virement et le
 * chèque attendent la confirmation d'un second valideur.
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
        PaymentDetails details,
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
        return status.open() && expiresAt != null && now.isAfter(expiresAt) ? PaymentStatus.EXPIRED : status;
    }

    /** Vrai pour le virement et le chèque, déclarés puis confirmés ou rejetés par un second valideur. */
    public boolean declared() {
        return PaymentService.BANK_TRANSFER.equals(method) || PaymentService.CHEQUE.equals(method);
    }

    /** Vrai pour Orange Money, seul moyen qui passe par l'opérateur. */
    public boolean mobile() {
        return PaymentService.ORANGE_MONEY.equals(method);
    }

    PaymentRequest confirmedBy(Instant at, String transaction, String username) {
        PaymentRequest confirmed = confirmed(at, transaction);
        return new PaymentRequest(id, reference, subjectType, subjectId, subjectLabel, method, provider, amount,
                currency, instalment, instalments, payerPhone, merchant, details.confirmedBy(username),
                confirmed.status, createdAt, createdBy, expiresAt, notifiedAt, confirmed.confirmedAt,
                confirmed.transactionId, failedAt, failureReason, cancelledAt, cancelledBy, expiredAt, anomaly,
                lastCheckedAt, updatedAt, version);
    }

    /** Même demande, validée au nom d'un autre administrateur avec ce motif (ADR-0049). */
    PaymentRequest onBehalf(String reason) {
        return new PaymentRequest(id, reference, subjectType, subjectId, subjectLabel, method, provider, amount,
                currency, instalment, instalments, payerPhone, merchant, details.onBehalf(reason), status, createdAt,
                createdBy, expiresAt, notifiedAt, confirmedAt, transactionId, failedAt, failureReason, cancelledAt,
                cancelledBy, expiredAt, anomaly, lastCheckedAt, updatedAt, version);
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
                currency, instalment, instalments, payerPhone, merchant, details, newStatus, createdAt, createdBy,
                expiresAt, notified, confirmed, transaction, failed, reason, cancelled, cancelledByUser, expired, kind,
                lastCheckedAt, updatedAt, version);
    }
}
