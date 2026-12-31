package com.skyrocket.core.billing;

import com.skyrocket.core.common.tenancy.TenantContext;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/**
 * Demandes de paiement du locataire courant (isolation par RLS), comptes marchands et correspondance globale
 * référence → locataire ({@code billing.payment_lookup}), seule lecture hors locataire, pour les notifications de
 * l'opérateur et l'interrogation planifiée.
 */
@Repository
class PaymentRequestRepository {

    /** Locataire et demande d'une référence ; {@code open} tant que la demande attend une réponse. */
    record Lookup(String reference, UUID tenantId, UUID requestId, boolean open, Instant nextCheckAt) {}

    private static final String COLUMNS = "id, reference, subject_type, subject_id, subject_label, method, provider,"
            + " amount, currency, instalment, instalments, payer_phone, merchant_holder_kind, merchant_holder_name,"
            + " merchant_account_code, status, created_at, created_by, expires_at, notified_at, confirmed_at,"
            + " transaction_id, failed_at, failure_reason, cancelled_at, cancelled_by, expired_at, anomaly,"
            + " last_checked_at, updated_at, version, payer_name, external_reference, bank_name, receipt_number,"
            + " cash_session_id, confirmed_by, on_behalf_reason";

    private final JdbcClient jdbc;

    PaymentRequestRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /**
     * Enregistre la demande et, pour Orange Money, sa correspondance à interroger à partir de {@code nextCheckAt}
     * ({@code null} pour les moyens hors ligne) ; {@code DuplicateKeyException} si une demande est déjà active.
     */
    PaymentRequest insert(PaymentRequest request, Instant nextCheckAt) {
        UUID id = jdbc.sql("insert into billing.payment_request (tenant_id, reference, subject_type, subject_id,"
                        + " subject_label, method, provider, amount, currency, instalment, instalments, payer_phone,"
                        + " merchant_holder_kind, merchant_holder_name, merchant_account_code, status, created_at,"
                        + " created_by, expires_at, confirmed_at, transaction_id, payer_name, external_reference,"
                        + " bank_name, receipt_number, cash_session_id, confirmed_by) values (:tenant, :reference,"
                        + " :subjectType, :subjectId, :subjectLabel, :method, :provider, :amount, :currency, :instalment,"
                        + " :instalments, :payerPhone, :holderKind, :holderName, :accountCode, :status, :createdAt,"
                        + " :createdBy, :expiresAt, :confirmedAt, :transactionId, :payerName, :externalReference,"
                        + " :bankName, :receiptNumber, :cashSessionId, :confirmedBy) returning id")
                .param("tenant", TenantContext.require())
                .param("reference", request.reference())
                .param("subjectType", request.subjectType())
                .param("subjectId", request.subjectId())
                .param("subjectLabel", request.subjectLabel())
                .param("method", request.method())
                .param("provider", request.provider())
                .param("amount", request.amount())
                .param("currency", request.currency())
                .param("instalment", request.instalment())
                .param("instalments", request.instalments())
                .param("payerPhone", request.payerPhone())
                .param("holderKind", request.merchant().holderKind())
                .param("holderName", request.merchant().holderName())
                .param("accountCode", request.merchant().accountCode())
                .param("status", request.status().name())
                .param("createdAt", Timestamp.from(request.createdAt()))
                .param("createdBy", request.createdBy())
                .param("expiresAt", timestamp(request.expiresAt()))
                .param("confirmedAt", timestamp(request.confirmedAt()))
                .param("transactionId", request.transactionId())
                .param("payerName", request.details().payerName())
                .param("externalReference", request.details().externalReference())
                .param("bankName", request.details().bankName())
                .param("receiptNumber", request.details().receiptNumber())
                .param("cashSessionId", request.details().cashSessionId())
                .param("confirmedBy", request.details().confirmedBy())
                .query(UUID.class)
                .single();
        if (nextCheckAt == null) {
            return find(id).orElseThrow();
        }
        jdbc.sql("insert into billing.payment_lookup (reference, tenant_id, request_id, open, next_check_at)"
                        + " values (:reference, :tenant, :id, :open, :next)")
                .param("reference", request.reference())
                .param("tenant", TenantContext.require())
                .param("id", id)
                .param("open", request.status().open())
                .param("next", Timestamp.from(nextCheckAt))
                .update();
        return find(id).orElseThrow();
    }

    /**
     * Réécrit l'état et les horodatages de la demande, incrémente sa version et met à jour sa correspondance ;
     * {@code OptimisticLockingFailureException} si elle n'est plus {@code expectedVersion}.
     */
    PaymentRequest update(PaymentRequest request, long expectedVersion) {
        int updated = jdbc.sql("update billing.payment_request set status = :status, notified_at = :notifiedAt,"
                        + " confirmed_at = :confirmedAt, transaction_id = :transactionId, failed_at = :failedAt,"
                        + " failure_reason = :failureReason, cancelled_at = :cancelledAt, cancelled_by = :cancelledBy,"
                        + " expired_at = :expiredAt, anomaly = :anomaly, confirmed_by = :confirmedBy,"
                        + " on_behalf_reason = :onBehalfReason, updated_at = now(), version = version + 1"
                        + " where id = :id and version = :version")
                .param("status", request.status().name())
                .param("notifiedAt", timestamp(request.notifiedAt()))
                .param("confirmedAt", timestamp(request.confirmedAt()))
                .param("transactionId", request.transactionId())
                .param("failedAt", timestamp(request.failedAt()))
                .param("failureReason", request.failureReason())
                .param("cancelledAt", timestamp(request.cancelledAt()))
                .param("cancelledBy", request.cancelledBy())
                .param("expiredAt", timestamp(request.expiredAt()))
                .param("anomaly", request.anomaly())
                .param("confirmedBy", request.details().confirmedBy())
                .param("onBehalfReason", request.details().onBehalfReason())
                .param("id", request.id())
                .param("version", expectedVersion)
                .update();
        if (updated == 0) {
            throw new OptimisticLockingFailureException("Demande de paiement " + request.reference() + " modifiée");
        }
        jdbc.sql("update billing.payment_lookup set open = :open where request_id = :id")
                .param("open", request.status().open())
                .param("id", request.id())
                .update();
        return find(request.id()).orElseThrow();
    }

    /** Note l'interrogation de l'opérateur, sans changer la version de la demande. */
    void checked(PaymentRequest request, Instant at) {
        jdbc.sql("update billing.payment_request set last_checked_at = :at where id = :id")
                .param("at", Timestamp.from(at))
                .param("id", request.id())
                .update();
    }

    /** Heure de la prochaine interrogation planifiée d'une référence. */
    void scheduleNext(String reference, Instant next) {
        jdbc.sql("update billing.payment_lookup set next_check_at = :next where reference = :reference")
                .param("next", Timestamp.from(next))
                .param("reference", reference)
                .update();
    }

    /**
     * Garde la réponse de l'opérateur ; faux si le même {@code eventId} de ce fournisseur a déjà été reçu (rejeu).
     */
    boolean recordEvent(PaymentRequest request, PaymentNotification notification) {
        return jdbc.sql("insert into billing.payment_event (provider, event_id, tenant_id, request_id, source, status,"
                        + " transaction_id, amount, currency, occurred_at, reason) values (:provider, :eventId, :tenant,"
                        + " :request, :source, :status, :transactionId, :amount, :currency, :occurredAt, :reason)"
                        + " on conflict (provider, event_id) do nothing")
                .param("provider", notification.provider())
                .param("eventId", notification.eventId())
                .param("tenant", TenantContext.require())
                .param("request", request.id())
                .param("source", notification.source())
                .param("status", notification.status())
                .param("transactionId", notification.transactionId())
                .param("amount", notification.amount())
                .param("currency", notification.currency())
                .param("occurredAt", timestamp(notification.occurredAt()))
                .param("reason", notification.reason())
                .update() == 1;
    }

    /** Garde une notification signée dont la référence est inconnue ; un rejeu ne la double pas. */
    void insertOrphan(PaymentNotification notification) {
        jdbc.sql("insert into billing.orphan_notification (provider, event_id, reference, payload)"
                        + " values (:provider, :eventId, :reference, :payload) on conflict (provider, event_id) do nothing")
                .param("provider", notification.provider())
                .param("eventId", notification.eventId())
                .param("reference", notification.reference())
                .param("payload", notification.payload() == null ? "" : notification.payload())
                .update();
    }

    /** La demande, verrouillée jusqu'à la fin de la transaction. */
    Optional<PaymentRequest> findForUpdate(UUID id) {
        return jdbc.sql("select " + COLUMNS + " from billing.payment_request where id = :id for update")
                .param("id", id)
                .query(PaymentRequestRepository::request)
                .optional();
    }

    Optional<PaymentRequest> find(UUID id) {
        return jdbc.sql("select " + COLUMNS + " from billing.payment_request where id = :id")
                .param("id", id)
                .query(PaymentRequestRepository::request)
                .optional();
    }

    /** Demandes d'un objet, les plus récentes d'abord. */
    List<PaymentRequest> listBySubject(String subjectType, UUID subjectId) {
        return jdbc.sql("select " + COLUMNS + " from billing.payment_request where subject_type = :type"
                        + " and subject_id = :id order by created_at desc, id desc")
                .param("type", subjectType)
                .param("id", subjectId)
                .query(PaymentRequestRepository::request)
                .list();
    }

    /**
     * Sérialise les demandes d'un même objet jusqu'à la fin de la transaction (verrou consultatif), pour que deux
     * encaissements simultanés ne paient pas deux fois le même devis.
     */
    void lockSubject(UUID subjectId) {
        jdbc.sql("select 1 from pg_advisory_xact_lock(:key)")
                .param("key", subjectId.getMostSignificantBits() ^ subjectId.getLeastSignificantBits())
                .query(Integer.class)
                .single();
    }

    /** Demande active ({@code CREATED} ou {@code PENDING}, échue ou non) d'un objet, verrouillée. */
    Optional<PaymentRequest> active(String subjectType, UUID subjectId) {
        return jdbc.sql("select " + COLUMNS + " from billing.payment_request where subject_type = :type"
                        + " and subject_id = :id and status in ('CREATED', 'PENDING') for update")
                .param("type", subjectType)
                .param("id", subjectId)
                .query(PaymentRequestRepository::request)
                .optional();
    }

    Optional<MerchantAccount> merchant(String method) {
        return jdbc.sql("select method, holder_kind, holder_name, account_code from billing.merchant_account"
                        + " where method = :method")
                .param("method", method)
                .query((rs, row) -> new MerchantAccount(rs.getString("method"), rs.getString("holder_kind"),
                        rs.getString("holder_name"), rs.getString("account_code")))
                .optional();
    }

    /** Correspondance d'une référence, tous locataires confondus. */
    Optional<Lookup> lookup(String reference) {
        return jdbc.sql("select reference, tenant_id, request_id, open, next_check_at from billing.payment_lookup"
                        + " where reference = :reference")
                .param("reference", reference)
                .query(PaymentRequestRepository::lookup)
                .optional();
    }

    /** Demandes ouvertes dont l'interrogation est due à {@code now}, les plus en retard d'abord. */
    List<Lookup> dueLookups(Instant now, int limit) {
        return jdbc.sql("select reference, tenant_id, request_id, open, next_check_at from billing.payment_lookup"
                        + " where open and next_check_at <= :now order by next_check_at limit :limit")
                .param("now", Timestamp.from(now))
                .param("limit", limit)
                .query(PaymentRequestRepository::lookup)
                .list();
    }

    private static Lookup lookup(ResultSet rs, int row) throws SQLException {
        return new Lookup(rs.getString("reference"), rs.getObject("tenant_id", UUID.class),
                rs.getObject("request_id", UUID.class), rs.getBoolean("open"), instant(rs.getTimestamp("next_check_at")));
    }

    private static PaymentRequest request(ResultSet rs, int row) throws SQLException {
        return new PaymentRequest(
                rs.getObject("id", UUID.class),
                rs.getString("reference"),
                rs.getString("subject_type"),
                rs.getObject("subject_id", UUID.class),
                rs.getString("subject_label"),
                rs.getString("method"),
                rs.getString("provider"),
                rs.getBigDecimal("amount"),
                rs.getString("currency"),
                rs.getInt("instalment"),
                rs.getInt("instalments"),
                rs.getString("payer_phone"),
                new MerchantAccount(PaymentService.accountFor(rs.getString("method")),
                        rs.getString("merchant_holder_kind"), rs.getString("merchant_holder_name"),
                        rs.getString("merchant_account_code")),
                new PaymentDetails(rs.getString("payer_name"), rs.getString("external_reference"),
                        rs.getString("bank_name"), rs.getString("receipt_number"),
                        rs.getObject("cash_session_id", UUID.class), rs.getString("confirmed_by"),
                        rs.getString("on_behalf_reason")),
                PaymentStatus.valueOf(rs.getString("status")),
                instant(rs.getTimestamp("created_at")),
                rs.getString("created_by"),
                instant(rs.getTimestamp("expires_at")),
                instant(rs.getTimestamp("notified_at")),
                instant(rs.getTimestamp("confirmed_at")),
                rs.getString("transaction_id"),
                instant(rs.getTimestamp("failed_at")),
                rs.getString("failure_reason"),
                instant(rs.getTimestamp("cancelled_at")),
                rs.getString("cancelled_by"),
                instant(rs.getTimestamp("expired_at")),
                rs.getString("anomaly"),
                instant(rs.getTimestamp("last_checked_at")),
                instant(rs.getTimestamp("updated_at")),
                rs.getLong("version"));
    }

    private static Timestamp timestamp(Instant instant) {
        return instant == null ? null : Timestamp.from(instant);
    }

    private static Instant instant(Timestamp timestamp) {
        return timestamp == null ? null : timestamp.toInstant();
    }
}
