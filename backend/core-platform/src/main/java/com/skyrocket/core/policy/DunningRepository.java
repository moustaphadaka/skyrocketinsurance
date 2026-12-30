package com.skyrocket.core.policy;

import com.skyrocket.core.common.tenancy.TenantContext;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDate;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** Procédures de non-paiement du locataire courant : ajoutées à la mise en demeure, elles ne changent que par étape. */
@Repository
class DunningRepository {

    private static final String COLUMNS = "invoice_id, policy_id, notice_on, notice_document_id, suspended_on,"
            + " suspension_transaction_id, cancelled_on, cancellation_transaction_id, closed_on, outcome";

    private final JdbcClient jdbc;

    DunningRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /**
     * Ouvre la procédure de l'échéance par sa mise en demeure.
     *
     * @throws org.springframework.dao.DataIntegrityViolationException si le contrat a déjà une procédure ouverte, ou
     *     si l'échéance a déjà eu la sienne
     */
    void insertNotice(UUID invoiceId, UUID policyId, LocalDate noticeOn, UUID noticeDocumentId) {
        jdbc.sql("""
                        insert into policy.dunning (invoice_id, tenant_id, policy_id, notice_on, notice_document_id)
                        values (:invoice, :tenant, :policy, :noticeOn, :document)
                        """)
                .param("invoice", invoiceId)
                .param("tenant", TenantContext.require())
                .param("policy", policyId)
                .param("noticeOn", noticeOn)
                .param("document", noticeDocumentId)
                .update();
    }

    /** Enregistre la suspension d'une procédure ouverte et pas encore suspendue ; faux sinon. */
    boolean markSuspended(UUID invoiceId, LocalDate on, UUID transactionId) {
        return jdbc.sql("""
                        update policy.dunning set suspended_on = :on, suspension_transaction_id = :transaction
                        where invoice_id = :invoice and closed_on is null and suspended_on is null
                        """)
                .param("invoice", invoiceId)
                .param("on", on)
                .param("transaction", transactionId)
                .update() == 1;
    }

    /** Enregistre la résiliation d'une procédure ouverte et suspendue, et la clôt ({@code POLICY_ENDED}) ; faux sinon. */
    boolean markCancelled(UUID invoiceId, LocalDate on, UUID transactionId) {
        return jdbc.sql("""
                        update policy.dunning set cancelled_on = :on, cancellation_transaction_id = :transaction,
                          closed_on = :on, outcome = 'POLICY_ENDED'
                        where invoice_id = :invoice and closed_on is null and suspended_on is not null
                        """)
                .param("invoice", invoiceId)
                .param("on", on)
                .param("transaction", transactionId)
                .update() == 1;
    }

    /** Clôt une procédure ouverte ; faux si elle est déjà close ou n'existe pas. */
    boolean close(UUID invoiceId, LocalDate on, String outcome) {
        return jdbc.sql("""
                        update policy.dunning set closed_on = greatest(:on, notice_on), outcome = :outcome
                        where invoice_id = :invoice and closed_on is null
                        """)
                .param("invoice", invoiceId)
                .param("on", on)
                .param("outcome", outcome)
                .update() == 1;
    }

    Optional<Dunning> find(UUID invoiceId) {
        return jdbc.sql("select " + COLUMNS + " from policy.dunning where invoice_id = :invoice")
                .param("invoice", invoiceId)
                .query(this::map)
                .optional();
    }

    /** Procédure ouverte du contrat, s'il en a une. */
    Optional<Dunning> openFor(UUID policyId) {
        return jdbc.sql("select " + COLUMNS + " from policy.dunning where policy_id = :policy and closed_on is null")
                .param("policy", policyId)
                .query(this::map)
                .optional();
    }

    /** Procédures ouvertes du locataire courant. */
    List<Dunning> open() {
        return jdbc.sql("select " + COLUMNS + " from policy.dunning where closed_on is null")
                .query(this::map)
                .list();
    }

    /** Procédures de ces échéances, par échéance. */
    Map<UUID, Dunning> forInvoices(Collection<UUID> invoiceIds) {
        Map<UUID, Dunning> found = new LinkedHashMap<>();
        if (invoiceIds.isEmpty()) {
            return found;
        }
        jdbc.sql("select " + COLUMNS + " from policy.dunning where invoice_id = any(:invoices)")
                .param("invoices", invoiceIds.toArray(UUID[]::new))
                .query(this::map)
                .list()
                .forEach(dunning -> found.put(dunning.invoiceId(), dunning));
        return found;
    }

    private Dunning map(ResultSet rs, int row) throws SQLException {
        return new Dunning(
                rs.getObject("invoice_id", UUID.class),
                rs.getObject("policy_id", UUID.class),
                rs.getObject("notice_on", LocalDate.class),
                rs.getObject("notice_document_id", UUID.class),
                rs.getObject("suspended_on", LocalDate.class),
                rs.getObject("suspension_transaction_id", UUID.class),
                rs.getObject("cancelled_on", LocalDate.class),
                rs.getObject("cancellation_transaction_id", UUID.class),
                rs.getObject("closed_on", LocalDate.class),
                rs.getString("outcome"));
    }
}
