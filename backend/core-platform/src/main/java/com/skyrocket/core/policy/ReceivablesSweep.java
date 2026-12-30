package com.skyrocket.core.policy;

import com.skyrocket.core.billing.Invoice;
import com.skyrocket.core.billing.Invoices;
import com.skyrocket.core.common.tenancy.TenantContext;
import com.skyrocket.core.org.TenantDirectory;
import java.time.LocalDate;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Tâche quotidienne des impayés (§5.8, §5.11), locataire par locataire, échéance par échéance : pour chaque échéance
 * émise due au plus tard au premier avis d'échéance (trente jours par défaut), et pour l'échéance de chaque procédure
 * restée ouverte (une échéance payée dont la remise en vigueur a échoué au lettrage, par exemple), la relance due puis
 * l'étape due de la procédure de non-paiement, chacune dans sa transaction. Un échec est journalisé et compté une fois
 * par échéance sans arrêter les autres. Une seconde passe le même jour ne change rien.
 */
@Component
public class ReceivablesSweep {

    private static final Logger LOG = LoggerFactory.getLogger(ReceivablesSweep.class);

    /** Bilan d'une passe : relances, mises en demeure, suspensions, résiliations, échéances en échec. */
    public record Result(int reminded, int noticed, int suspended, int cancelled, int failed) {

        static final Result NONE = new Result(0, 0, 0, 0, 0);

        Result plus(Result other) {
            return new Result(reminded + other.reminded, noticed + other.noticed, suspended + other.suspended,
                    cancelled + other.cancelled, failed + other.failed);
        }
    }

    private final TenantDirectory tenants;
    private final Invoices invoices;
    private final PolicyReceivables receivables;
    private final ReceivablesProperties properties;
    private final DunningRepository dunnings;
    private final TransactionTemplate transactions;

    ReceivablesSweep(TenantDirectory tenants, Invoices invoices, PolicyReceivables receivables,
            ReceivablesProperties properties, DunningRepository dunnings,
            PlatformTransactionManager transactionManager) {
        this.tenants = tenants;
        this.invoices = invoices;
        this.receivables = receivables;
        this.properties = properties;
        this.dunnings = dunnings;
        this.transactions = new TransactionTemplate(transactionManager);
    }

    /** Passe du jour {@code today} sur chaque locataire ; rend le bilan cumulé. */
    public Result sweep(LocalDate today) {
        Result total = Result.NONE;
        for (UUID tenant : tenants.tenantIds()) {
            total = total.plus(sweep(tenant, today, null));
        }
        LOG.info("Impayés du {} : {} relances, {} mises en demeure, {} suspensions, {} résiliations, {} échecs", today,
                total.reminded(), total.noticed(), total.suspended(), total.cancelled(), total.failed());
        return total;
    }

    /** Passe du jour {@code today} sur un locataire, sur les seules échéances du contrat {@code policyId} s'il est donné. */
    Result sweep(UUID tenant, LocalDate today, UUID policyId) {
        return TenantContext.callAs(tenant, () -> {
            int ahead = properties.offsets().stream().filter(offset -> offset < 0).map(offset -> -offset)
                    .max(Integer::compare).orElse(0);
            List<UUID> due = inTransaction(() -> {
                Set<UUID> ids = new LinkedHashSet<>();
                invoices.unpaidDueBy(today.plusDays(ahead)).stream()
                        .filter(invoice -> policyId == null || policyId.equals(invoice.subjectId()))
                        .map(Invoice::id)
                        .forEach(ids::add);
                dunnings.open().stream()
                        .filter(dunning -> policyId == null || policyId.equals(dunning.policyId()))
                        .map(Dunning::invoiceId)
                        .forEach(ids::add);
                return List.copyOf(ids);
            });
            Result total = Result.NONE;
            for (UUID invoice : due) {
                total = total.plus(one(invoice, today));
            }
            return total;
        });
    }

    private Result one(UUID invoice, LocalDate today) {
        int reminded = 0;
        int failed = 0;
        try {
            Optional<Integer> reminder = inTransaction(() -> receivables.remind(invoice, today));
            reminded = reminder.isPresent() ? 1 : 0;
        } catch (RuntimeException failure) {
            LOG.warn("Échéance {} non relancée", invoice, failure);
            failed = 1;
        }
        try {
            DunningStep step = inTransaction(() -> receivables.dun(invoice, today));
            return new Result(reminded, step == DunningStep.FORMAL_NOTICE ? 1 : 0,
                    step == DunningStep.SUSPENSION ? 1 : 0, step == DunningStep.CANCELLATION ? 1 : 0, failed);
        } catch (RuntimeException failure) {
            LOG.warn("Procédure de non-paiement de l'échéance {} non menée", invoice, failure);
            return new Result(reminded, 0, 0, 0, 1);
        }
    }

    private <T> T inTransaction(Supplier<T> work) {
        return transactions.execute(status -> work.get());
    }
}
