package com.skyrocket.core.billing;

import com.skyrocket.core.common.tenancy.TenantContext;
import com.skyrocket.core.product.SalePrice.SaleTax;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

/** Quittances du locataire courant (RLS) et leur numérotation par année. */
@Repository
class InvoiceRepository {

    private static final String COLUMNS = "id, number, kind, subject_type, subject_id, subject_label, party_id,"
            + " instalment, instalments, endorsement, term, due_date, currency, net_premium, policy_fee, taxes,"
            + " tax_lines::text as tax_lines, rounding, total, status, payment_request_id, payment_reference,"
            + " payment_method, transaction_id, paid_at, cancelled_at, cancelled_by, cancel_reason, refund_of,"
            + " refund_method, refund_reference, refunded_at, refunded_by, document_id, issued_at, issued_by, version";
    /** Ordre d'un objet : les échéances par terme, puis les primes d'avenant et les remboursements, par émission. */
    private static final String ORDER = " order by term nulls last, instalment nulls last, id";
    private static final TypeReference<List<SaleTax>> TAXES = new TypeReference<>() {};

    private final JdbcClient jdbc;
    private final ObjectMapper json;

    InvoiceRepository(JdbcClient jdbc, ObjectMapper json) {
        this.jdbc = jdbc;
        this.json = json;
    }

    /** Numéro suivant du locataire pour l'année : « QUI-2027-000001 ». Atomique : deux appels simultanés diffèrent. */
    String nextNumber(int year) {
        int last = jdbc.sql("insert into billing.invoice_counter (tenant_id, year, last) values (:tenant, :year, 1)"
                        + " on conflict (tenant_id, year) do update set last = billing.invoice_counter.last + 1"
                        + " returning last")
                .param("tenant", TenantContext.require())
                .param("year", year)
                .query(Integer.class)
                .single();
        return "QUI-%d-%06d".formatted(year, last);
    }

    Invoice insert(Invoice invoice) {
        UUID id = jdbc.sql("""
                        insert into billing.invoice (tenant_id, number, kind, subject_type, subject_id, subject_label,
                          party_id, instalment, instalments, endorsement, term, due_date, currency, net_premium, policy_fee, taxes,
                          tax_lines, rounding, total, status, payment_request_id, payment_reference, payment_method,
                          transaction_id, paid_at, refund_of, issued_at, issued_by)
                        values (:tenant, :number, :kind, :subjectType, :subjectId, :subjectLabel, :partyId,
                          :instalment, :instalments, :endorsement, :term, :dueDate, :currency, :netPremium, :policyFee, :taxes,
                          cast(:taxLines as jsonb), :rounding, :total, :status, :paymentRequestId, :paymentReference,
                          :paymentMethod, :transactionId, :paidAt, :refundOf, :issuedAt, :issuedBy)
                        returning id
                        """)
                .param("tenant", TenantContext.require())
                .param("number", invoice.number())
                .param("kind", invoice.kind().name())
                .param("subjectType", invoice.subjectType())
                .param("subjectId", invoice.subjectId())
                .param("subjectLabel", invoice.subjectLabel())
                .param("partyId", invoice.partyId())
                .param("instalment", invoice.instalment())
                .param("instalments", invoice.instalments())
                .param("endorsement", invoice.endorsement())
                .param("term", invoice.term())
                .param("dueDate", invoice.dueDate())
                .param("currency", invoice.currency())
                .param("netPremium", invoice.netPremium())
                .param("policyFee", invoice.policyFee())
                .param("taxes", invoice.taxes())
                .param("taxLines", json.writeValueAsString(invoice.taxLines()))
                .param("rounding", invoice.rounding())
                .param("total", invoice.total())
                .param("status", invoice.status().name())
                .param("paymentRequestId", invoice.paymentRequestId())
                .param("paymentReference", invoice.paymentReference())
                .param("paymentMethod", invoice.paymentMethod())
                .param("transactionId", invoice.transactionId())
                .param("paidAt", timestamp(invoice.paidAt()))
                .param("refundOf", invoice.refundOf() == null ? null : invoice.refundOf().name())
                .param("issuedAt", Timestamp.from(invoice.issuedAt()))
                .param("issuedBy", invoice.issuedBy())
                .query(UUID.class)
                .single();
        return find(id).orElseThrow();
    }

    /**
     * Réécrit l'état, le lettrage, l'annulation et le remboursement de la quittance et incrémente sa version ;
     * {@code OptimisticLockingFailureException} si elle n'est plus {@code expectedVersion}.
     */
    Invoice update(Invoice invoice, long expectedVersion) {
        int updated = jdbc.sql("""
                        update billing.invoice set status = :status, payment_request_id = :paymentRequestId,
                          payment_reference = :paymentReference, payment_method = :paymentMethod,
                          transaction_id = :transactionId, paid_at = :paidAt, cancelled_at = :cancelledAt,
                          cancelled_by = :cancelledBy, cancel_reason = :cancelReason, refund_method = :refundMethod,
                          refund_reference = :refundReference, refunded_at = :refundedAt, refunded_by = :refundedBy,
                          updated_at = now(), version = version + 1
                        where id = :id and version = :version
                        """)
                .param("status", invoice.status().name())
                .param("paymentRequestId", invoice.paymentRequestId())
                .param("paymentReference", invoice.paymentReference())
                .param("paymentMethod", invoice.paymentMethod())
                .param("transactionId", invoice.transactionId())
                .param("paidAt", timestamp(invoice.paidAt()))
                .param("cancelledAt", timestamp(invoice.cancelledAt()))
                .param("cancelledBy", invoice.cancelledBy())
                .param("cancelReason", invoice.cancelReason())
                .param("refundMethod", invoice.refundMethod())
                .param("refundReference", invoice.refundReference())
                .param("refundedAt", timestamp(invoice.refundedAt()))
                .param("refundedBy", invoice.refundedBy())
                .param("id", invoice.id())
                .param("version", expectedVersion)
                .update();
        if (updated == 0) {
            throw new OptimisticLockingFailureException("Quittance " + invoice.number() + " modifiée");
        }
        return find(invoice.id()).orElseThrow();
    }

    /** Rattache le PDF de la quittance, sans changer sa version (le document se déduit de la quittance). */
    void attachDocument(UUID invoiceId, UUID documentId) {
        jdbc.sql("update billing.invoice set document_id = :document, updated_at = now() where id = :id")
                .param("document", documentId)
                .param("id", invoiceId)
                .update();
    }

    Optional<Invoice> find(UUID id) {
        return jdbc.sql("select " + COLUMNS + " from billing.invoice where id = :id")
                .param("id", id)
                .query(this::map)
                .optional();
    }

    /** Quittance verrouillée jusqu'à la fin de la transaction. */
    Optional<Invoice> findForUpdate(UUID id) {
        return jdbc.sql("select " + COLUMNS + " from billing.invoice where id = :id for update")
                .param("id", id)
                .query(this::map)
                .optional();
    }

    List<Invoice> forSubject(String subjectType, UUID subjectId) {
        return jdbc.sql("select " + COLUMNS + " from billing.invoice where subject_type = :type and subject_id = :id"
                        + ORDER)
                .param("type", subjectType)
                .param("id", subjectId)
                .query(this::map)
                .list();
    }

    /** Quittances de l'objet {@code subjectId}, quel que soit son type d'objet. */
    List<Invoice> forSubjectId(UUID subjectId) {
        return jdbc.sql("select " + COLUMNS + " from billing.invoice where subject_id = :id" + ORDER)
                .param("id", subjectId)
                .query(this::map)
                .list();
    }

    /** Première quittance de l'objet {@code subjectId}, quel que soit son type d'objet. */
    Optional<Invoice> firstOf(UUID subjectId) {
        return jdbc.sql("select " + COLUMNS + " from billing.invoice where subject_id = :id" + ORDER + " limit 1")
                .param("id", subjectId)
                .query(this::map)
                .optional();
    }

    /** Quittances d'un objet, verrouillées jusqu'à la fin de la transaction. */
    List<Invoice> forSubjectLocked(String subjectType, UUID subjectId) {
        return jdbc.sql("select " + COLUMNS + " from billing.invoice where subject_type = :type and subject_id = :id"
                        + ORDER + " for update")
                .param("type", subjectType)
                .param("id", subjectId)
                .query(this::map)
                .list();
    }

    /** Échéances émises ({@code PREMIUM}, {@code ISSUED}) des contrats, échues au plus tard le {@code dueBy}. */
    List<Invoice> unpaidDueBy(LocalDate dueBy) {
        return jdbc.sql("select " + COLUMNS + " from billing.invoice where kind = 'PREMIUM' and status = 'ISSUED'"
                        + " and subject_type = 'POLICY' and due_date <= :dueBy order by due_date, subject_id, term,"
                        + " instalment nulls last, id")
                .param("dueBy", dueBy)
                .query(this::map)
                .list();
    }

    /** Enregistre la relance ; faux si l'échéance a déjà eu la relance de ce décalage. */
    boolean insertReminder(UUID invoiceId, int offsetDays, LocalDate on) {
        return jdbc.sql("""
                        insert into billing.invoice_reminder (tenant_id, invoice_id, offset_days, reminded_on)
                        values (:tenant, :invoice, :offset, :on)
                        on conflict (invoice_id, offset_days) do nothing
                        """)
                .param("tenant", TenantContext.require())
                .param("invoice", invoiceId)
                .param("offset", offsetDays)
                .param("on", on)
                .update() == 1;
    }

    /** Relances de ces échéances, dans l'ordre des décalages. */
    List<InvoiceReminder> reminders(Collection<UUID> invoiceIds) {
        if (invoiceIds.isEmpty()) {
            return List.of();
        }
        return jdbc.sql("select invoice_id, offset_days, reminded_on from billing.invoice_reminder"
                        + " where invoice_id = any(:invoices) order by invoice_id, offset_days")
                .param("invoices", invoiceIds.toArray(UUID[]::new))
                .query((rs, row) -> new InvoiceReminder(rs.getObject("invoice_id", UUID.class),
                        rs.getInt("offset_days"), rs.getObject("reminded_on", LocalDate.class)))
                .list();
    }

    private Invoice map(ResultSet rs, int row) throws SQLException {
        return new Invoice(
                rs.getObject("id", UUID.class),
                rs.getString("number"),
                InvoiceKind.valueOf(rs.getString("kind")),
                rs.getString("subject_type"),
                rs.getObject("subject_id", UUID.class),
                rs.getString("subject_label"),
                rs.getObject("party_id", UUID.class),
                rs.getObject("instalment", Integer.class),
                rs.getObject("instalments", Integer.class),
                rs.getObject("endorsement", Integer.class),
                rs.getObject("term", Integer.class),
                rs.getObject("due_date", LocalDate.class),
                rs.getString("currency"),
                rs.getBigDecimal("net_premium"),
                rs.getBigDecimal("policy_fee"),
                rs.getBigDecimal("taxes"),
                json.readValue(rs.getString("tax_lines"), TAXES),
                rs.getBigDecimal("rounding"),
                rs.getBigDecimal("total"),
                InvoiceStatus.valueOf(rs.getString("status")),
                rs.getObject("payment_request_id", UUID.class),
                rs.getString("payment_reference"),
                rs.getString("payment_method"),
                rs.getString("transaction_id"),
                instant(rs.getTimestamp("paid_at")),
                instant(rs.getTimestamp("cancelled_at")),
                rs.getString("cancelled_by"),
                rs.getString("cancel_reason"),
                rs.getString("refund_of") == null ? null : RefundReason.valueOf(rs.getString("refund_of")),
                rs.getString("refund_method"),
                rs.getString("refund_reference"),
                instant(rs.getTimestamp("refunded_at")),
                rs.getString("refunded_by"),
                rs.getObject("document_id", UUID.class),
                instant(rs.getTimestamp("issued_at")),
                rs.getString("issued_by"),
                rs.getLong("version"));
    }

    private static Timestamp timestamp(Instant instant) {
        return instant == null ? null : Timestamp.from(instant);
    }

    private static Instant instant(Timestamp timestamp) {
        return timestamp == null ? null : timestamp.toInstant();
    }
}
