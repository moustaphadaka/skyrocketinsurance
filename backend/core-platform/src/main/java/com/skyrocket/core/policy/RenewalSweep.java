package com.skyrocket.core.policy;

import com.skyrocket.core.common.tenancy.TenantContext;
import com.skyrocket.core.org.TenantDirectory;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;
import java.util.function.Supplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Tâche quotidienne des renouvellements (§5.7), locataire par locataire, contrat par contrat, chacun dans sa
 * transaction : un échec est journalisé et compté sans arrêter les autres. Au jour donné, les propositions ouvertes
 * arrivées à leur terme sont réglées (tacite reconduction : renouvelé même impayé ; temporaire : expirée), puis les
 * contrats entrés dans la fenêtre de préavis sont proposés aux conditions inchangées. Une seconde passe le même jour ne
 * change rien.
 */
@Component
public class RenewalSweep {

    private static final Logger LOG = LoggerFactory.getLogger(RenewalSweep.class);

    /** Bilan d'une passe : propositions émises, contrats renouvelés, propositions expirées, échecs. */
    public record Result(int prepared, int renewed, int lapsed, int failed) {

        static final Result NONE = new Result(0, 0, 0, 0);

        Result plus(Result other) {
            return new Result(prepared + other.prepared, renewed + other.renewed, lapsed + other.lapsed,
                    failed + other.failed);
        }
    }

    private final TenantDirectory tenants;
    private final PolicyRepository policies;
    private final RenewalRepository renewals;
    private final PolicyRenewals service;
    private final RenewalProperties properties;
    private final TransactionTemplate transactions;

    RenewalSweep(TenantDirectory tenants, PolicyRepository policies, RenewalRepository renewals,
            PolicyRenewals service, RenewalProperties properties, PlatformTransactionManager transactionManager) {
        this.tenants = tenants;
        this.policies = policies;
        this.renewals = renewals;
        this.service = service;
        this.properties = properties;
        this.transactions = new TransactionTemplate(transactionManager);
    }

    /** Passe du jour {@code today} sur chaque locataire ; rend le bilan cumulé. */
    public Result sweep(LocalDate today) {
        Result total = Result.NONE;
        for (UUID tenant : tenants.tenantIds()) {
            total = total.plus(sweep(tenant, today));
        }
        LOG.info("Renouvellements du {} : {} proposés, {} renouvelés, {} expirés, {} échecs", today, total.prepared(),
                total.renewed(), total.lapsed(), total.failed());
        return total;
    }

    /** Passe du jour {@code today} sur un locataire. */
    Result sweep(UUID tenant, LocalDate today) {
        return TenantContext.callAs(tenant, () -> {
            Instant now = Instant.now().truncatedTo(ChronoUnit.MICROS);
            int prepared = 0;
            int renewed = 0;
            int lapsed = 0;
            int failed = 0;
            List<UUID> due = inTransaction(() -> renewals.openStartingBy(today).stream()
                    .map(PolicyRenewal::id)
                    .toList());
            for (UUID renewal : due) {
                try {
                    RenewalState state = inTransaction(() -> service.settleDue(renewal, now));
                    switch (state) {
                        case ACCEPTED -> renewed++;
                        case LAPSED -> lapsed++;
                        default -> {
                            LOG.warn("Proposition de renouvellement {} échue restée {}", renewal, state);
                            failed++;
                        }
                    }
                } catch (RuntimeException failure) {
                    LOG.warn("Proposition de renouvellement {} échue non réglée", renewal, failure);
                    failed++;
                }
            }
            List<UUID> candidates = inTransaction(() -> policies.endingBetween(today,
                    today.plusDays(properties.noticeDays())));
            for (UUID policy : candidates) {
                try {
                    if (inTransaction(() -> service.prepareDue(policy, today))) {
                        prepared++;
                    }
                } catch (RuntimeException failure) {
                    LOG.warn("Renouvellement du contrat {} non proposé", policy, failure);
                    failed++;
                }
            }
            return new Result(prepared, renewed, lapsed, failed);
        });
    }

    private <T> T inTransaction(Supplier<T> work) {
        return transactions.execute(status -> work.get());
    }
}
