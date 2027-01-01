package com.skyrocket.core.billing;

import com.skyrocket.core.common.tenancy.TenantContext;
import com.skyrocket.core.org.CommissionAcquisition;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** Rattachements et lignes de commission du locataire courant (RLS). */
@Repository
class CommissionRepository {

    private static final String COLUMNS = "id, subject_type, subject_id, subject_label, invoice_id, invoice_number,"
            + " intermediary, channel, product_code, base, rate, amount, currency, acquisition, status, acquired_on,"
            + " reverses";

    private final JdbcClient jdbc;

    CommissionRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    void assign(String subjectType, UUID subjectId, String intermediary, Instant at, String by) {
        jdbc.sql("insert into billing.commission_assignment (tenant_id, subject_type, subject_id, intermediary,"
                        + " assigned_at, assigned_by) values (:tenant, :type, :subject, :intermediary, :at, :by)"
                        + " on conflict (tenant_id, subject_type, subject_id) do nothing")
                .param("tenant", TenantContext.require())
                .param("type", subjectType)
                .param("subject", subjectId)
                .param("intermediary", intermediary)
                .param("at", java.sql.Timestamp.from(at))
                .param("by", by)
                .update();
    }

    Optional<String> intermediary(UUID subjectId) {
        return jdbc.sql("select intermediary from billing.commission_assignment where subject_id = :subject")
                .param("subject", subjectId)
                .query(String.class)
                .optional();
    }

    CommissionLine insert(CommissionLine line, Instant at, String by) {
        return jdbc.sql("insert into billing.commission_line (tenant_id, subject_type, subject_id, subject_label,"
                        + " invoice_id, invoice_number, intermediary, channel, product_code, base, rate, amount, currency,"
                        + " acquisition, status, acquired_on, reverses, created_at, created_by)"
                        + " values (:tenant, :subjectType, :subjectId, :subjectLabel, :invoiceId, :invoiceNumber,"
                        + " :intermediary, :channel, :productCode, :base, :rate, :amount, :currency, :acquisition,"
                        + " :status, :acquiredOn, :reverses, :at, :by) returning " + COLUMNS)
                .param("tenant", TenantContext.require())
                .param("subjectType", line.subjectType())
                .param("subjectId", line.subjectId())
                .param("subjectLabel", line.subjectLabel())
                .param("invoiceId", line.invoiceId())
                .param("invoiceNumber", line.invoiceNumber())
                .param("intermediary", line.intermediary())
                .param("channel", line.channel())
                .param("productCode", line.productCode())
                .param("base", line.base())
                .param("rate", line.rate())
                .param("amount", line.amount())
                .param("currency", line.currency())
                .param("acquisition", line.acquisition().name())
                .param("status", line.status().name())
                .param("acquiredOn", line.acquiredOn())
                .param("reverses", line.reverses())
                .param("at", java.sql.Timestamp.from(at))
                .param("by", by)
                .query(CommissionRepository::map)
                .single();
    }

    /** Lignes de l'objet, dans l'ordre de création. */
    List<CommissionLine> forSubject(UUID subjectId) {
        return jdbc.sql("select " + COLUMNS + " from billing.commission_line where subject_id = :subject"
                        + " order by created_at, id")
                .param("subject", subjectId)
                .query(CommissionRepository::map)
                .list();
    }

    /** Lignes acquises de l'intermédiaire entre {@code from} et {@code to} inclus, par date puis numéro de quittance. */
    List<CommissionLine> acquiredBetween(String intermediary, LocalDate from, LocalDate to) {
        return jdbc.sql("select " + COLUMNS + " from billing.commission_line where intermediary = :intermediary"
                        + " and status = 'ACQUIRED' and acquired_on between :from and :to"
                        + " order by acquired_on, invoice_number, created_at, id")
                .param("intermediary", intermediary)
                .param("from", from)
                .param("to", to)
                .query(CommissionRepository::map)
                .list();
    }

    /** Lignes de la quittance, dans l'ordre de création. */
    List<CommissionLine> forInvoice(UUID invoiceId) {
        return jdbc.sql("select " + COLUMNS + " from billing.commission_line where invoice_id = :invoice"
                        + " order by created_at, id")
                .param("invoice", invoiceId)
                .query(CommissionRepository::map)
                .list();
    }

    /** Acquiert les lignes en attente de la quittance le {@code on} ; rend celles qui ont changé. */
    List<CommissionLine> acquire(UUID invoiceId, LocalDate on) {
        return jdbc.sql("update billing.commission_line set status = 'ACQUIRED', acquired_on = :on,"
                        + " version = version + 1 where invoice_id = :invoice and status = 'PENDING'"
                        + " returning " + COLUMNS)
                .param("invoice", invoiceId)
                .param("on", on)
                .query(CommissionRepository::map)
                .list()
                .stream()
                .sorted(java.util.Comparator.comparing(CommissionLine::id))
                .toList();
    }

    /** Annule les lignes en attente de la quittance ; rend celles qui ont changé. */
    List<CommissionLine> cancelPending(UUID invoiceId) {
        return jdbc.sql("update billing.commission_line set status = 'CANCELLED', version = version + 1"
                        + " where invoice_id = :invoice and status = 'PENDING' returning " + COLUMNS)
                .param("invoice", invoiceId)
                .query(CommissionRepository::map)
                .list()
                .stream()
                .sorted(java.util.Comparator.comparing(CommissionLine::id))
                .toList();
    }

    /** Vrai si la ligne a déjà sa reprise. */
    boolean reversed(UUID lineId) {
        return jdbc.sql("select count(*) from billing.commission_line where reverses = :line")
                .param("line", lineId)
                .query(Long.class)
                .single() > 0;
    }

    static CommissionLine map(ResultSet rs, int row) throws SQLException {
        return new CommissionLine(
                rs.getObject("id", UUID.class),
                rs.getString("subject_type"),
                rs.getObject("subject_id", UUID.class),
                rs.getString("subject_label"),
                rs.getObject("invoice_id", UUID.class),
                rs.getString("invoice_number"),
                rs.getString("intermediary"),
                rs.getString("channel"),
                rs.getString("product_code"),
                rs.getBigDecimal("base"),
                rs.getBigDecimal("rate"),
                rs.getBigDecimal("amount"),
                rs.getString("currency"),
                CommissionAcquisition.valueOf(rs.getString("acquisition")),
                CommissionStatus.valueOf(rs.getString("status")),
                rs.getObject("acquired_on", LocalDate.class),
                rs.getObject("reverses", UUID.class));
    }
}
