package com.skyrocket.core.billing;

import com.skyrocket.core.common.tenancy.TenantContext;
import com.skyrocket.core.product.SalePrice.SaleTax;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

/** Quittances du locataire courant (RLS) et leur numérotation par année. */
@Repository
class InvoiceRepository {

    private static final String COLUMNS = "id, number, subject_type, subject_id, subject_label, instalment, instalments,"
            + " due_date, currency, net_premium, policy_fee, taxes, tax_lines::text as tax_lines, rounding, total,"
            + " status, payment_request_id, payment_reference, payment_method, transaction_id, paid_at, issued_at,"
            + " issued_by, version";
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
                        insert into billing.invoice (tenant_id, number, subject_type, subject_id, subject_label,
                          instalment, instalments, due_date, currency, net_premium, policy_fee, taxes, tax_lines,
                          rounding, total, status, payment_request_id, payment_reference, payment_method,
                          transaction_id, paid_at, issued_at, issued_by)
                        values (:tenant, :number, :subjectType, :subjectId, :subjectLabel, :instalment, :instalments,
                          :dueDate, :currency, :netPremium, :policyFee, :taxes, cast(:taxLines as jsonb), :rounding,
                          :total, :status, :paymentRequestId, :paymentReference, :paymentMethod, :transactionId,
                          :paidAt, :issuedAt, :issuedBy)
                        returning id
                        """)
                .param("tenant", TenantContext.require())
                .param("number", invoice.number())
                .param("subjectType", invoice.subjectType())
                .param("subjectId", invoice.subjectId())
                .param("subjectLabel", invoice.subjectLabel())
                .param("instalment", invoice.instalment())
                .param("instalments", invoice.instalments())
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
                .param("paidAt", invoice.paidAt() == null ? null : Timestamp.from(invoice.paidAt()))
                .param("issuedAt", Timestamp.from(invoice.issuedAt()))
                .param("issuedBy", invoice.issuedBy())
                .query(UUID.class)
                .single();
        return jdbc.sql("select " + COLUMNS + " from billing.invoice where id = :id")
                .param("id", id)
                .query(this::map)
                .single();
    }

    List<Invoice> forSubject(String subjectType, UUID subjectId) {
        return jdbc.sql("select " + COLUMNS + " from billing.invoice where subject_type = :type and subject_id = :id"
                        + " order by instalment")
                .param("type", subjectType)
                .param("id", subjectId)
                .query(this::map)
                .list();
    }

    private Invoice map(ResultSet rs, int row) throws SQLException {
        return new Invoice(
                rs.getObject("id", UUID.class),
                rs.getString("number"),
                InvoiceKind.PREMIUM,
                rs.getString("subject_type"),
                rs.getObject("subject_id", UUID.class),
                rs.getString("subject_label"),
                null,
                rs.getObject("instalment", Integer.class),
                rs.getObject("instalments", Integer.class),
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
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                instant(rs.getTimestamp("issued_at")),
                rs.getString("issued_by"),
                rs.getLong("version"));
    }

    private static Instant instant(Timestamp timestamp) {
        return timestamp == null ? null : timestamp.toInstant();
    }
}
