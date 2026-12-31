package com.skyrocket.core.billing;

import com.skyrocket.core.common.tenancy.TenantContext;
import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** Sessions de caisse et numérotation des reçus du locataire courant (isolation par RLS). */
@Repository
class CashSessionRepository {

    private static final String SELECT = "select s.id, s.cashier, s.status, s.currency, s.opening_float, s.opened_at,"
            + " coalesce(r.total, 0) as cash_total, coalesce(r.receipts, 0) as receipt_count, s.closed_at,"
            + " s.expected_amount, s.counted_amount, s.discrepancy, s.justification, s.deposit_reference,"
            + " s.approved_at, s.approved_by, s.approval_comment, s.on_behalf_reason, s.updated_at, s.version"
            + " from billing.cash_session s left join lateral (select sum(p.amount) as total, count(*) as receipts"
            + " from billing.payment_request p where p.cash_session_id = s.id and p.status = 'CONFIRMED') r on true";

    private final JdbcClient jdbc;

    CashSessionRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** Ouvre la session ; {@code DuplicateKeyException} si le caissier en a déjà une ouverte. */
    CashSession insert(String cashier, String currency, BigDecimal openingFloat, Instant openedAt) {
        UUID id = jdbc.sql("insert into billing.cash_session (tenant_id, cashier, status, currency, opening_float,"
                        + " opened_at, updated_at) values (:tenant, :cashier, 'OPEN', :currency, :float, :at, :at)"
                        + " returning id")
                .param("tenant", TenantContext.require())
                .param("cashier", cashier)
                .param("currency", currency)
                .param("float", openingFloat)
                .param("at", Timestamp.from(openedAt))
                .query(UUID.class)
                .single();
        return find(id).orElseThrow();
    }

    Optional<CashSession> find(UUID id) {
        return jdbc.sql(SELECT + " where s.id = :id").param("id", id).query(CashSessionRepository::map).optional();
    }

    /** Verrouille la session (clôture, approbation, encaissement) puis la relit. */
    Optional<CashSession> lock(UUID id) {
        return jdbc.sql("select id from billing.cash_session where id = :id for update")
                .param("id", id)
                .query(UUID.class)
                .optional()
                .flatMap(this::find);
    }

    /** Session ouverte du caissier, verrouillée si {@code lock}. */
    Optional<CashSession> open(String cashier, boolean lock) {
        return jdbc.sql("select id from billing.cash_session where cashier = :cashier and status = 'OPEN'"
                        + (lock ? " for update" : ""))
                .param("cashier", cashier)
                .query(UUID.class)
                .optional()
                .flatMap(this::find);
    }

    /** Sessions, les plus récentes d'abord, après la session {@code after} ; d'un seul caissier si {@code cashier}. */
    List<CashSession> list(String cashier, CashSessionStatus status, UUID after, int limit) {
        StringBuilder sql = new StringBuilder(SELECT).append(" where true");
        if (cashier != null) {
            sql.append(" and s.cashier = :cashier");
        }
        if (status != null) {
            sql.append(" and s.status = :status");
        }
        if (after != null) {
            sql.append(" and s.id < :after");
        }
        sql.append(" order by s.id desc limit :limit");
        JdbcClient.StatementSpec spec = jdbc.sql(sql.toString()).param("limit", limit);
        if (cashier != null) {
            spec = spec.param("cashier", cashier);
        }
        if (status != null) {
            spec = spec.param("status", status.name());
        }
        if (after != null) {
            spec = spec.param("after", after);
        }
        return spec.query(CashSessionRepository::map).list();
    }

    /** Clôture : montants figés par le serveur ; faux si la version a changé. */
    boolean close(CashSession session, Instant at, BigDecimal expected, BigDecimal counted, BigDecimal discrepancy,
            String justification, String depositReference) {
        return jdbc.sql("update billing.cash_session set status = 'CLOSED', closed_at = :at, expected_amount = :expected,"
                        + " counted_amount = :counted, discrepancy = :discrepancy, justification = :justification,"
                        + " deposit_reference = :deposit, updated_at = :at, version = version + 1"
                        + " where id = :id and version = :version and status = 'OPEN'")
                .param("at", Timestamp.from(at))
                .param("expected", expected)
                .param("counted", counted)
                .param("discrepancy", discrepancy)
                .param("justification", justification)
                .param("deposit", depositReference)
                .param("id", session.id())
                .param("version", session.version())
                .update() == 1;
    }

    boolean approve(CashSession session, Instant at, String approvedBy, String comment, String onBehalfReason) {
        return jdbc.sql("update billing.cash_session set status = 'APPROVED', approved_at = :at, approved_by = :by,"
                        + " approval_comment = :comment, on_behalf_reason = :onBehalfReason, updated_at = :at,"
                        + " version = version + 1"
                        + " where id = :id and version = :version and status = 'CLOSED'")
                .param("at", Timestamp.from(at))
                .param("by", approvedBy)
                .param("comment", comment)
                .param("onBehalfReason", onBehalfReason)
                .param("id", session.id())
                .param("version", session.version())
                .update() == 1;
    }

    /** Reçus de la session, dans l'ordre d'encaissement. */
    List<CashReceipt> receipts(UUID sessionId) {
        return jdbc.sql("select id, reference, receipt_number, subject_type, subject_id, subject_label, amount,"
                        + " currency, payer_name,"
                        + " confirmed_at from billing.payment_request where cash_session_id = :id and status = 'CONFIRMED'"
                        + " order by confirmed_at, id")
                .param("id", sessionId)
                .query((rs, row) -> new CashReceipt(rs.getObject("id", UUID.class), rs.getString("reference"),
                        rs.getString("receipt_number"), rs.getString("subject_type"),
                        rs.getObject("subject_id", UUID.class),
                        rs.getString("subject_label"), rs.getBigDecimal("amount"), rs.getString("currency"),
                        rs.getString("payer_name"), instant(rs, "confirmed_at")))
                .list();
    }

    /** Prochain numéro de reçu de l'année : {@code REC-2026-000001}. */
    String nextReceipt(int year) {
        int last = jdbc.sql("insert into billing.receipt_counter (tenant_id, year, last) values (:tenant, :year, 1)"
                        + " on conflict (tenant_id, year) do update set last = billing.receipt_counter.last + 1"
                        + " returning last")
                .param("tenant", TenantContext.require())
                .param("year", year)
                .query(Integer.class)
                .single();
        return "REC-%d-%06d".formatted(year, last);
    }

    private static CashSession map(ResultSet rs, int row) throws SQLException {
        return new CashSession(
                rs.getObject("id", UUID.class),
                rs.getString("cashier"),
                CashSessionStatus.valueOf(rs.getString("status")),
                rs.getString("currency"),
                rs.getBigDecimal("opening_float"),
                instant(rs, "opened_at"),
                rs.getBigDecimal("cash_total"),
                rs.getInt("receipt_count"),
                instant(rs, "closed_at"),
                rs.getBigDecimal("expected_amount"),
                rs.getBigDecimal("counted_amount"),
                rs.getBigDecimal("discrepancy"),
                rs.getString("justification"),
                rs.getString("deposit_reference"),
                instant(rs, "approved_at"),
                rs.getString("approved_by"),
                rs.getString("approval_comment"),
                rs.getString("on_behalf_reason"),
                instant(rs, "updated_at"),
                rs.getLong("version"));
    }

    private static Instant instant(ResultSet rs, String column) throws SQLException {
        Timestamp value = rs.getTimestamp(column);
        return value == null ? null : value.toInstant();
    }
}
