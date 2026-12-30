package com.skyrocket.core.policy;

import static com.skyrocket.core.billing.BillingFixtures.AGENT;
import static com.skyrocket.core.billing.BillingFixtures.ANY;
import static org.assertj.core.api.Assertions.assertThat;

import com.skyrocket.core.audit.AuditEntry;
import com.skyrocket.core.billing.BillingFixtures;
import com.skyrocket.core.billing.CashDesk;
import com.skyrocket.core.billing.Invoice;
import com.skyrocket.core.billing.InvoiceStatus;
import com.skyrocket.core.billing.PaymentInput;
import com.skyrocket.core.billing.PaymentService;
import com.skyrocket.core.messaging.internal.MemoryMessageBox;
import com.skyrocket.core.quote.Quote;
import com.skyrocket.core.quote.QuoteService;
import com.skyrocket.core.support.IntegrationTest;
import com.skyrocket.core.support.OwnerDatabase;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Supplier;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * Tâche quotidienne des renouvellements (§5.7), au jour passé en paramètre : elle propose les contrats entrés dans la
 * fenêtre de préavis, reconduit au lendemain du terme un contrat annuel même impayé et laisse expirer un contrat
 * temporaire ; contrat par contrat, chacun dans sa transaction, locataire par locataire.
 */
class RenewalSweepTest extends IntegrationTest {

    @Autowired
    RenewalSweep sweep;

    @Autowired
    PolicyRenewals renewals;

    @Autowired
    PolicyLifecycle lifecycle;

    @Autowired
    PolicyService policies;

    @Autowired
    PolicyLedger ledger;

    @Autowired
    QuoteService quotes;

    @Autowired
    PaymentService payments;

    @Autowired
    CashDesk desk;

    @Autowired
    MemoryMessageBox box;

    private record Issued(BillingFixtures fixtures, Policy policy) {

        <T> T as(Supplier<T> work) {
            return fixtures.as(work);
        }

        UUID id() {
            return policy.id();
        }

        UUID tenant() {
            return fixtures.tenant;
        }

        LocalDate dayAfter() {
            return policy.endsOn().plusDays(1);
        }
    }

    private static LocalDate today() {
        return LocalDate.now(ZoneOffset.UTC);
    }

    private Issued issued(BillingFixtures fixtures) {
        Quote ready = fixtures.ready(today().plusDays(10));
        fixtures.as(() -> desk.current(AGENT).orElseGet(() -> desk.open(AGENT, BigDecimal.ZERO)));
        fixtures.as(() -> payments.request(AGENT, ready.id(),
                new PaymentInput("CASH", null, null, null, "Mamadou Diallo")));
        return new Issued(fixtures, fixtures.as(() -> policies.bind(AGENT, ready.id(), ANY)));
    }

    /** Contrat d'un an payé par semestre, effet dans dix jours. */
    private Issued annual() {
        return issued(BillingFixtures.withInstalments(quotes, box, "SEMESTRIEL"));
    }

    /** Contrat temporaire d'un mois, payé comptant, effet dans dix jours. */
    private Issued monthly() {
        return issued(BillingFixtures.withTerm(quotes, box, 1, "ANNUEL"));
    }

    private RenewalSweep.Result run(Issued issued, LocalDate day) {
        return sweep.sweep(issued.tenant(), day);
    }

    private PolicyRenewal current(Issued issued) {
        return issued.as(() -> renewals.current(AGENT, issued.id())).orElseThrow();
    }

    private List<Invoice> term(Issued issued, int term) {
        return issued.as(() -> policies.invoices(AGENT, issued.id())).stream()
                .filter(invoice -> Integer.valueOf(term).equals(invoice.term()))
                .toList();
    }

    private Policy reread(Issued issued) {
        return issued.as(() -> policies.find(AGENT, issued.id()));
    }

    private List<String> history(Issued issued) {
        return issued.as(() -> policies.history(AGENT, issued.id())).stream().map(AuditEntry::action).toList();
    }

    @Test
    void la_tache_prepare_les_contrats_entres_dans_la_fenetre() {
        Issued issued = annual();
        LocalDate before = issued.policy().endsOn().minusDays(401);

        assertThat(run(issued, before)).isEqualTo(new RenewalSweep.Result(0, 0, 0, 0));
        assertThat(issued.as(() -> renewals.current(AGENT, issued.id()))).isEmpty();

        RenewalSweep.Result result = run(issued, today());

        assertThat(result).isEqualTo(new RenewalSweep.Result(1, 0, 0, 0));
        PolicyRenewal proposal = current(issued);
        assertThat(proposal.state()).isEqualTo(RenewalState.PROPOSED);
        assertThat(proposal.term()).isEqualTo(2);
        assertThat(proposal.mode()).isEqualTo(RenewalMode.TACIT);
        assertThat(proposal.preparedBy()).isEqualTo("system:renewal");
        assertThat(proposal.changes()).isEmpty();
        assertThat(term(issued, 2)).extracting(Invoice::status)
                .containsExactly(InvoiceStatus.ISSUED, InvoiceStatus.ISSUED);
        assertThat(history(issued)).contains("policy.renewal.prepared");
    }

    @Test
    void elle_ignore_un_contrat_non_renouvele() {
        Issued issued = annual();
        issued.as(() -> renewals.decline(AGENT, issued.id(), ANY,
                new NonRenewalInput(NonRenewalReason.INSURED_REQUEST, null)));

        assertThat(run(issued, today())).isEqualTo(new RenewalSweep.Result(0, 0, 0, 0));
        assertThat(run(issued, issued.dayAfter())).isEqualTo(new RenewalSweep.Result(0, 0, 0, 0));

        assertThat(term(issued, 2)).isEmpty();
        assertThat(reread(issued).term()).isEqualTo(1);
    }

    @Test
    void au_lendemain_du_terme_un_contrat_annuel_est_reconduit_impaye() {
        Issued issued = annual();
        run(issued, today());
        PolicyRenewal proposal = current(issued);

        RenewalSweep.Result result = run(issued, issued.dayAfter());

        assertThat(result.renewed()).isEqualTo(1);
        assertThat(result.failed()).isZero();
        Policy after = reread(issued);
        assertThat(after.term()).isEqualTo(2);
        assertThat(after.termStartsOn()).isEqualTo(proposal.startsOn());
        assertThat(after.endsOn()).isEqualTo(proposal.endsOn());
        PolicyRenewal accepted = issued.as(() -> repositoryState(issued, proposal.id()));
        assertThat(accepted.state()).isEqualTo(RenewalState.ACCEPTED);
        assertThat(accepted.decidedBy()).isEqualTo("system:renewal");
        assertThat(term(issued, 2)).extracting(Invoice::status)
                .containsExactly(InvoiceStatus.ISSUED, InvoiceStatus.ISSUED);
        assertThat(issued.as(() -> ledger.transactions(issued.id())).getLast().type())
                .isEqualTo(PolicyTransactionType.RENEWAL);
        assertThat(issued.as(() -> lifecycle.coverage(AGENT, issued.id(), proposal.startsOn(), null)).status())
                .isEqualTo(PolicyStatus.IN_FORCE);
    }

    @Autowired
    RenewalRepository repository;

    private PolicyRenewal repositoryState(Issued issued, UUID id) {
        return repository.find(id).orElseThrow();
    }

    @Test
    void au_lendemain_du_terme_un_contrat_temporaire_expire() {
        Issued issued = monthly();
        run(issued, today());
        PolicyRenewal proposal = current(issued);
        assertThat(proposal.mode()).isEqualTo(RenewalMode.TEMPORARY);
        assertThat(term(issued, 2)).isNotEmpty();

        RenewalSweep.Result result = run(issued, issued.dayAfter());

        assertThat(result).isEqualTo(new RenewalSweep.Result(0, 0, 1, 0));
        assertThat(current(issued).state()).isEqualTo(RenewalState.LAPSED);
        assertThat(term(issued, 2)).extracting(Invoice::status).containsOnly(InvoiceStatus.CANCELLED);
        Policy after = reread(issued);
        assertThat(after.term()).isEqualTo(1);
        assertThat(after.endsOn()).isEqualTo(issued.policy().endsOn());
        assertThat(issued.as(() -> lifecycle.coverage(AGENT, issued.id(), issued.dayAfter(), null)).status())
                .isEqualTo(PolicyStatus.EXPIRED);
        assertThat(history(issued)).contains("policy.renewal.lapsed");
    }

    @Test
    void une_seconde_passe_ne_change_rien() {
        Issued issued = annual();
        run(issued, today());
        List<Invoice> invoices = issued.as(() -> policies.invoices(AGENT, issued.id()));

        assertThat(run(issued, today())).isEqualTo(new RenewalSweep.Result(0, 0, 0, 0));
        assertThat(issued.as(() -> policies.invoices(AGENT, issued.id()))).isEqualTo(invoices);

        run(issued, issued.dayAfter());
        Policy renewed = reread(issued);
        int transactions = issued.as(() -> ledger.transactions(issued.id())).size();

        assertThat(run(issued, issued.dayAfter())).isEqualTo(new RenewalSweep.Result(0, 0, 0, 0));
        assertThat(reread(issued).version()).isEqualTo(renewed.version());
        assertThat(issued.as(() -> ledger.transactions(issued.id()))).hasSize(transactions);
    }

    @Test
    void un_echec_sur_un_contrat_n_arrete_pas_les_autres() {
        Issued broken = annual();
        Quote ready = broken.fixtures().ready(today().plusDays(12));
        broken.as(() -> payments.request(AGENT, ready.id(),
                new PaymentInput("CASH", null, null, null, "Mamadou Diallo")));
        Issued sound = new Issued(broken.fixtures(), broken.as(() -> policies.bind(AGENT, ready.id(), ANY)));
        OwnerDatabase.execute("update policy.policy set inputs = inputs - 'zone' where id = '%s'"
                .formatted(broken.id()));

        RenewalSweep.Result result = run(broken, today());

        assertThat(result).isEqualTo(new RenewalSweep.Result(1, 0, 0, 1));
        assertThat(broken.as(() -> renewals.current(AGENT, broken.id()))).isEmpty();
        assertThat(current(sound).state()).isEqualTo(RenewalState.PROPOSED);
    }

    @Test
    void elle_parcourt_chaque_locataire() {
        Issued first = annual();
        Issued second = monthly();
        assertThat(first.tenant()).isNotEqualTo(second.tenant());

        RenewalSweep.Result result = sweep.sweep(today());

        assertThat(result.prepared()).isGreaterThanOrEqualTo(2);
        assertThat(current(first).state()).isEqualTo(RenewalState.PROPOSED);
        assertThat(current(second).state()).isEqualTo(RenewalState.PROPOSED);
        assertThat(current(first).preparedBy()).isEqualTo("system:renewal");
    }
}
