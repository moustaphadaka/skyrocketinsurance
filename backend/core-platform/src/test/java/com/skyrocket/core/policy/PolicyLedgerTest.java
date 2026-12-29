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
                    BigDecimal.TEN, "GNF", policy.endsOn(), null, null), next);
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

    private Issued issuedFrom(LocalDate effectiveDate) {
        BillingFixtures fixtures = BillingFixtures.withBank(quotes, box);
        Quote ready = fixtures.ready(effectiveDate);
        fixtures.as(() -> desk.current(AGENT).orElseGet(() -> desk.open(AGENT, BigDecimal.ZERO)));
        fixtures.as(() -> payments.request(AGENT, ready.id(),
                new PaymentInput("CASH", null, null, null, "Mamadou Diallo")));
        return new Issued(fixtures, fixtures.as(() -> policies.bind(AGENT, ready.id(), ANY)));
    }

    private PolicyTransaction record(Issued issued, PolicyTransactionType type, LocalDate effective,
            List<Segment> next, DuplicateDocument duplicateOf) {
        Policy policy = issued.policy();
        return issued.fixtures().as(() -> ledger.record(policy, new PolicyTransaction(null, policy.id(), 0, type,
                effective, Instant.now(), "souscripteur", duplicateOf == null ? "NULLITY" : "LOST", null, null, null,
                policy.endsOn(), null, duplicateOf), next));
    }

    @Test
    void l_annulation_clot_les_versions_et_ouvre_une_version_nulle() {
        Issued issued = issued();
        Policy policy = issued.policy();
        LocalDate start = startOf(policy);
        Instant before = Instant.now();
        List<Segment> suspended = issued.fixtures().as(() -> PolicyTimeline.suspend(
                ledger.currentSegments(policy.id()), start.plusDays(20), policy.endsOn()));
        record(issued, PolicyTransactionType.SUSPENSION, start.plusDays(20), suspended, null);

        record(issued, PolicyTransactionType.ANNULMENT, start,
                PolicyTimeline.annul(suspended, start, start.plusDays(1), AnnulmentReason.NULLITY), null);

        assertThat(issued.fixtures().as(() -> ledger.currentSegments(policy.id())))
                .containsExactly(new Segment(PolicyStatus.VOID, start, null));
        assertThat(issued.fixtures().as(() -> policies.find(AGENT, policy.id())).status())
                .isEqualTo(PolicyStatus.VOID);
        // Telle que connue avant l'annulation, la garantie courait.
        List<Segment> known = issued.fixtures().as(() -> ledger.segmentsAsOf(policy.id(), before));
        assertThat(PolicyTimeline.statusOn(known, start.plusDays(5), policy.endsOn())).isEqualTo(PolicyStatus.IN_FORCE);
    }

    @Test
    void le_contrat_annule_avant_son_debut_se_lit_annule() {
        LocalDate today = LocalDate.now(ZoneOffset.UTC);
        Issued issued = issuedFrom(today.plusDays(5));
        Policy policy = issued.policy();
        assertThat(startOf(policy)).isEqualTo(today.plusDays(5));

        record(issued, PolicyTransactionType.ANNULMENT, startOf(policy), PolicyTimeline.annul(
                issued.fixtures().as(() -> ledger.currentSegments(policy.id())), startOf(policy), today,
                AnnulmentReason.ISSUANCE_ERROR), null);

        assertThat(issued.fixtures().as(() -> policies.find(AGENT, policy.id())).status())
                .isEqualTo(PolicyStatus.VOID);
        assertThat(issued.fixtures().as(() -> policies.list(AGENT, new PolicyFilter(policy.partyId(), null), 50,
                null)))
                .filteredOn(summary -> summary.id().equals(policy.id()))
                .singleElement()
                .satisfies(summary -> assertThat(summary.status()).isEqualTo(PolicyStatus.VOID));
    }

    @Test
    void un_duplicata_n_ouvre_aucune_version() {
        Issued issued = issued();
        Policy policy = issued.policy();
        List<Segment> current = issued.fixtures().as(() -> ledger.currentSegments(policy.id()));
        Integer versions = issued.fixtures().as(() -> jdbc.sql("select count(*) from policy.version where policy_id = :p")
                .param("p", policy.id()).query(Integer.class).single());

        record(issued, PolicyTransactionType.DUPLICATE, LocalDate.now(ZoneOffset.UTC), current,
                DuplicateDocument.ATTESTATION);

        assertThat(issued.fixtures().as(() -> jdbc.sql("select count(*) from policy.version where policy_id = :p")
                .param("p", policy.id()).query(Integer.class).single())).isEqualTo(versions);
        assertThat(issued.fixtures().as(() -> ledger.currentSegments(policy.id()))).isEqualTo(current);
        assertThat(issued.fixtures().as(() -> ledger.transactions(policy.id())).getLast()).satisfies(transaction -> {
            assertThat(transaction.type()).isEqualTo(PolicyTransactionType.DUPLICATE);
            assertThat(transaction.duplicateOf()).isEqualTo(DuplicateDocument.ATTESTATION);
        });
    }

    @Test
    void duplicate_of_n_existe_que_pour_un_duplicata() {
        Issued issued = issued();
        Policy policy = issued.policy();
        LocalDate today = LocalDate.now(ZoneOffset.UTC);

        assertThatThrownBy(() -> record(issued, PolicyTransactionType.DUPLICATE, today,
                issued.fixtures().as(() -> ledger.currentSegments(policy.id())), null))
                .isInstanceOf(DataAccessException.class)
                .hasMessageContaining("transaction_duplicate_type_check");
        assertThatThrownBy(() -> record(issued, PolicyTransactionType.SUSPENSION, today,
                issued.fixtures().as(() -> ledger.currentSegments(policy.id())), DuplicateDocument.POLICY_SCHEDULE))
                .isInstanceOf(DataAccessException.class)
                .hasMessageContaining("transaction_duplicate_type_check");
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
