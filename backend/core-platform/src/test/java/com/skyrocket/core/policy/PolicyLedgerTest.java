package com.skyrocket.core.policy;

import static com.skyrocket.core.billing.BillingFixtures.AGENT;
import static com.skyrocket.core.billing.BillingFixtures.ANY;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.skyrocket.core.billing.BillingFixtures;
import com.skyrocket.core.billing.CashDesk;
import com.skyrocket.core.billing.PaymentInput;
import com.skyrocket.core.billing.PaymentService;
import com.skyrocket.core.messaging.internal.MemoryMessageBox;
import com.skyrocket.core.policy.PolicyTimeline.Segment;
import com.skyrocket.core.quote.Quote;
import com.skyrocket.core.quote.QuoteService;
import com.skyrocket.core.support.IntegrationTest;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.simple.JdbcClient;

/** Transactions immuables et versions bi-temporelles du contrat (§5.6, §10, ADR-0006). */
class PolicyLedgerTest extends IntegrationTest {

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

    @Autowired
    JdbcClient jdbc;

    private record Issued(BillingFixtures fixtures, Policy policy) {}

    private Issued issued() {
        BillingFixtures fixtures = BillingFixtures.withBank(quotes, box);
        Quote ready = fixtures.ready();
        fixtures.as(() -> desk.current(AGENT).orElseGet(() -> desk.open(AGENT, BigDecimal.ZERO)));
        fixtures.as(() -> payments.request(AGENT, ready.id(),
                new PaymentInput("CASH", null, null, null, "Mamadou Diallo")));
        return new Issued(fixtures, fixtures.as(() -> policies.bind(AGENT, ready.id(), ANY)));
    }

    private static LocalDate startOf(Policy policy) {
        return policy.startsAt().atZone(ZoneOffset.UTC).toLocalDate();
    }

    @Test
    void l_emission_ouvre_la_premiere_transaction_et_version() {
        Issued issued = issued();
        Policy policy = issued.policy();

        List<PolicyTransaction> transactions = issued.fixtures().as(() -> ledger.transactions(policy.id()));
        assertThat(transactions).singleElement().satisfies(transaction -> {
            assertThat(transaction.sequence()).isEqualTo(1);
            assertThat(transaction.type()).isEqualTo(PolicyTransactionType.NEW_BUSINESS);
            assertThat(transaction.effectiveOn()).isEqualTo(startOf(policy));
            assertThat(transaction.recordedBy()).isEqualTo("agent");
            assertThat(transaction.endsOn()).isEqualTo(policy.endsOn());
        });
        assertThat(issued.fixtures().as(() -> ledger.currentSegments(policy.id())))
                .containsExactly(new Segment(PolicyStatus.IN_FORCE, startOf(policy), policy.endsOn().plusDays(1)));
        assertThat(policy.status()).isEqualTo(PolicyStatus.IN_FORCE);
    }

    @Test
    void une_transaction_enregistree_remplace_les_versions_courantes_et_garde_l_historique() {
        Issued issued = issued();
        Policy policy = issued.policy();
        LocalDate effect = startOf(policy).plusDays(30);
        Instant before = Instant.now();

        issued.fixtures().as(() -> {
            List<Segment> next = PolicyTimeline.cancel(ledger.currentSegments(policy.id()), effect);
            ledger.record(policy, new PolicyTransaction(null, policy.id(), 0, PolicyTransactionType.CANCELLATION,
                    effect, Instant.now(), "souscripteur", CancellationReason.VEHICLE_SOLD.name(), null,
                    BigDecimal.TEN, "GNF", policy.endsOn(), null), next);
            return null;
        });

        assertThat(issued.fixtures().as(() -> ledger.currentSegments(policy.id()))).containsExactly(
                new Segment(PolicyStatus.IN_FORCE, startOf(policy), effect),
                new Segment(PolicyStatus.CANCELLED, effect, null));
        // Lecture bi-temporelle : telle que connue avant l'enregistrement, la garantie court encore après l'effet.
        List<Segment> known = issued.fixtures().as(() -> ledger.segmentsAsOf(policy.id(), before));
        assertThat(PolicyTimeline.statusOn(known, effect.plusDays(10), policy.endsOn()))
                .isEqualTo(PolicyStatus.IN_FORCE);
        assertThat(issued.fixtures().as(() -> ledger.transactions(policy.id())))
                .extracting(PolicyTransaction::sequence, PolicyTransaction::type)
                .containsExactly(
                        org.assertj.core.groups.Tuple.tuple(1, PolicyTransactionType.NEW_BUSINESS),
                        org.assertj.core.groups.Tuple.tuple(2, PolicyTransactionType.CANCELLATION));
        Policy reread = issued.fixtures().as(() -> policies.find(AGENT, policy.id()));
        assertThat(reread.status()).isEqualTo(effect.isAfter(LocalDate.now(ZoneOffset.UTC))
                ? PolicyStatus.IN_FORCE : PolicyStatus.CANCELLED);
    }

    @Test
    void deux_versions_courantes_qui_se_chevauchent_sont_refusees() {
        Issued issued = issued();
        Policy policy = issued.policy();
        UUID transaction = issued.fixtures().as(() -> ledger.transactions(policy.id())).getFirst().id();

        assertThatThrownBy(() -> issued.fixtures().as(() -> jdbc.sql("""
                        insert into policy.version (tenant_id, policy_id, transaction_id, status, valid, recorded)
                        values (current_setting('app.tenant_id')::uuid, :policy, :transaction, 'SUSPENDED',
                          daterange(:from, null), tstzrange(now(), null))
                        """)
                .param("policy", policy.id())
                .param("transaction", transaction)
                .param("from", startOf(policy).plusDays(5))
                .update()))
                .isInstanceOf(DataAccessException.class)
                .hasMessageContaining("version_no_overlap");
    }

    @Test
    void une_transaction_ne_se_modifie_pas() {
        Issued issued = issued();

        issued.fixtures().as(() -> {
            assertThatThrownBy(() -> jdbc.sql("update policy.transaction set reason = 'falsifie'").update())
                    .isInstanceOf(DataAccessException.class)
                    .hasMessageContaining("permission denied");
            assertThatThrownBy(() -> jdbc.sql("delete from policy.transaction").update())
                    .isInstanceOf(DataAccessException.class)
                    .hasMessageContaining("permission denied");
            assertThatThrownBy(() -> jdbc.sql("update policy.version set status = 'CANCELLED'").update())
                    .isInstanceOf(DataAccessException.class)
                    .hasMessageContaining("permission denied");
            return null;
        });
    }
}
