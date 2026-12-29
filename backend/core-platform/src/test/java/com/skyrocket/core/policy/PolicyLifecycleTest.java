package com.skyrocket.core.policy;

import static com.skyrocket.core.billing.BillingFixtures.ADMIN;
import static com.skyrocket.core.billing.BillingFixtures.AGENT;
import static com.skyrocket.core.billing.BillingFixtures.ANY;
import static com.skyrocket.core.billing.BillingFixtures.BROKER;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.assertj.core.groups.Tuple.tuple;

import com.skyrocket.core.attestation.Attestation;
import com.skyrocket.core.attestation.AttestationStatus;
import com.skyrocket.core.attestation.Attestations;
import com.skyrocket.core.audit.AuditEntry;
import com.skyrocket.core.billing.BillingFixtures;
import com.skyrocket.core.billing.CashDesk;
import com.skyrocket.core.billing.PaymentInput;
import com.skyrocket.core.billing.PaymentService;
import com.skyrocket.core.document.StoredDocument;
import com.skyrocket.core.messaging.internal.MemoryMessageBox;
import com.skyrocket.core.policy.PolicyTimeline.Segment;
import com.skyrocket.core.quote.Quote;
import com.skyrocket.core.quote.QuoteService;
import com.skyrocket.core.support.IntegrationTest;
import com.skyrocket.core.support.OwnerDatabase;
import com.skyrocket.kernel.error.BusinessException;
import com.skyrocket.kernel.error.ErrorCode;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.LongConsumer;
import java.util.function.Supplier;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** Gestion du contrat (§5.6, §10) : résiliation simulée puis confirmée, suspension, remise en vigueur. */
class PolicyLifecycleTest extends IntegrationTest {

    @Autowired
    PolicyLifecycle lifecycle;

    @Autowired
    PolicyService policies;

    @Autowired
    PolicyLedger ledger;

    @Autowired
    Attestations attestations;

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

        LocalDate start() {
            return policy.startsAt().atZone(ZoneOffset.UTC).toLocalDate();
        }
    }

    /** Contrat émis, payé en espèces, prenant effet dans dix jours. */
    private Issued issued() {
        BillingFixtures fixtures = BillingFixtures.withBank(quotes, box);
        Quote ready = fixtures.ready();
        fixtures.as(() -> desk.current(AGENT).orElseGet(() -> desk.open(AGENT, BigDecimal.ZERO)));
        fixtures.as(() -> payments.request(AGENT, ready.id(),
                new PaymentInput("CASH", null, null, null, "Mamadou Diallo")));
        return new Issued(fixtures, fixtures.as(() -> policies.bind(AGENT, ready.id(), ANY)));
    }

    /** Délégation personnelle approuvée sur AUTO-PART-GN, avec ou sans le pouvoir de résilier. */
    private static void delegate(UUID tenant, String username, boolean canCancel) {
        OwnerDatabase.execute(
                """
                insert into org.delegation (tenant_id, holder_type, holder, valid_from, powers, status, proposed_by,
                                            decided_by, decided_at)
                values ('%s', 'USER', '%s', date '2026-01-01',
                        '{"products": ["AUTO-PART-GN"], "maxSumInsured": null, "maxDiscountPercent": "0",
                          "referralLevel": 0, "canIssue": true, "canCancel": %s, "maxClaimPayment": "0"}',
                        'APPROVED', 'adm', 'adm2', now())
                """.formatted(tenant, username, canCancel));
    }

    private static BusinessException refusal(Issued issued, Supplier<?> action) {
        Throwable thrown = catchThrowable(() -> issued.as(action));
        assertThat(thrown).isInstanceOf(BusinessException.class);
        return (BusinessException) thrown;
    }

    private static Instant midnight(LocalDate day) {
        return day.atStartOfDay(ZoneOffset.UTC).toInstant();
    }

    private Attestation attestation(Issued issued) {
        return issued.as(() -> attestations.forPolicy(AGENT, issued.policy().id())).orElseThrow();
    }

    @Test
    void la_simulation_ne_change_rien() {
        Issued issued = issued();
        Policy policy = issued.policy();
        LocalDate effect = issued.start().plusDays(30);

        CancellationSimulation simulation = issued.as(() -> lifecycle.simulateCancellation(AGENT, policy.id(), effect,
                CancellationReason.VEHICLE_SOLD));

        Refund expected = Refund.cancellation(policy.price().netPremium(), policy.currency(), issued.start(),
                policy.endsOn(), effect, CancellationReason.VEHICLE_SOLD);
        assertThat(simulation.effectiveOn()).isEqualTo(effect);
        assertThat(simulation.reason()).isEqualTo(CancellationReason.VEHICLE_SOLD);
        assertThat(simulation.refund()).isEqualTo(expected);
        assertThat(simulation.refund().amount()).isPositive();
        assertThat(simulation.attestationRevokedFrom()).isEqualTo(midnight(effect));
        assertThat(simulation.statusAfter()).isEqualTo(PolicyStatus.CANCELLED);
        assertThat(issued.as(() -> ledger.transactions(policy.id()))).hasSize(1);
        assertThat(attestation(issued).revokedAt()).isNull();
        assertThat(issued.as(() -> policies.find(AGENT, policy.id())).version()).isEqualTo(policy.version());
    }

    @Test
    void resilier_a_date_future_revoque_l_attestation_a_cette_date() {
        Issued issued = issued();
        Policy policy = issued.policy();
        LocalDate effect = issued.start().plusDays(30);

        Policy cancelled = issued.as(() -> lifecycle.cancel(AGENT, policy.id(), ANY, effect,
                CancellationReason.VEHICLE_SOLD, "Véhicule vendu le 12"));

        assertThat(cancelled.status()).isEqualTo(PolicyStatus.IN_FORCE);
        assertThat(cancelled.version()).isEqualTo(policy.version() + 1);
        Attestation attestation = attestation(issued);
        assertThat(attestation.revokedAt()).isEqualTo(midnight(effect));
        assertThat(attestation.status(midnight(effect).minusSeconds(1))).isEqualTo(AttestationStatus.VALID);
        assertThat(attestation.status(midnight(effect))).isEqualTo(AttestationStatus.REVOKED);
        assertThat(issued.as(() -> attestations.statusNow(attestation))).isEqualTo(AttestationStatus.NOT_YET_VALID);
    }

    @Test
    void resilier_produit_l_avenant_et_la_transaction() {
        Issued issued = issued();
        Policy policy = issued.policy();
        LocalDate effect = issued.start().plusDays(30);
        Refund expected = Refund.cancellation(policy.price().netPremium(), policy.currency(), issued.start(),
                policy.endsOn(), effect, CancellationReason.VEHICLE_SOLD);

        issued.as(() -> lifecycle.cancel(AGENT, policy.id(), ANY, effect, CancellationReason.VEHICLE_SOLD, null));

        List<PolicyTransaction> transactions = issued.as(() -> ledger.transactions(policy.id()));
        assertThat(transactions).extracting(PolicyTransaction::sequence, PolicyTransaction::type).containsExactly(
                tuple(1, PolicyTransactionType.NEW_BUSINESS), tuple(2, PolicyTransactionType.CANCELLATION));
        PolicyTransaction cancellation = transactions.get(1);
        assertThat(cancellation.effectiveOn()).isEqualTo(effect);
        assertThat(cancellation.reason()).isEqualTo("VEHICLE_SOLD");
        assertThat(cancellation.refund()).isEqualByComparingTo(expected.amount());
        assertThat(cancellation.currency()).isEqualTo(policy.currency());
        assertThat(cancellation.recordedBy()).isEqualTo("agent");
        assertThat(cancellation.documentId()).isNotNull();
        List<StoredDocument> documents = issued.as(() -> policies.documents(AGENT, policy.id()));
        assertThat(documents).filteredOn(document -> document.id().equals(cancellation.documentId())).singleElement()
                .satisfies(document -> {
                    assertThat(document.kind()).isEqualTo(PolicyDocuments.ENDORSEMENT);
                    assertThat(document.fileName()).isEqualTo(policy.number() + "-avenant-2.pdf");
                });
        assertThat(issued.as(() -> ledger.currentSegments(policy.id()))).containsExactly(
                new Segment(PolicyStatus.IN_FORCE, issued.start(), effect),
                new Segment(PolicyStatus.CANCELLED, effect, null));
        assertThat(issued.as(() -> policies.history(AGENT, policy.id())))
                .extracting(AuditEntry::action).contains("policy.cancelled");
    }

    @Test
    void resilier_des_aujourd_hui_rend_le_contrat_resilie() {
        BillingFixtures fixtures = BillingFixtures.withBank(quotes, box);
        LocalDate today = LocalDate.now(ZoneOffset.UTC);
        Quote ready = fixtures.ready(today);
        fixtures.as(() -> desk.current(AGENT).orElseGet(() -> desk.open(AGENT, BigDecimal.ZERO)));
        fixtures.as(() -> payments.request(AGENT, ready.id(),
                new PaymentInput("CASH", null, null, null, "Mamadou Diallo")));
        Policy policy = fixtures.as(() -> policies.bind(AGENT, ready.id(), ANY));

        Policy cancelled = fixtures.as(() -> lifecycle.cancel(AGENT, policy.id(), ANY, today,
                CancellationReason.INSURED_REQUEST, null));

        assertThat(cancelled.status()).isEqualTo(PolicyStatus.CANCELLED);
        Attestation attestation = fixtures.as(() -> attestations.forPolicy(AGENT, policy.id())).orElseThrow();
        assertThat(fixtures.as(() -> attestations.statusNow(attestation))).isEqualTo(AttestationStatus.REVOKED);
    }

    @Test
    void motif_de_l_assureur_sans_pouvoir_de_resiliation_refuse() {
        Issued issued = issued();
        Policy policy = issued.policy();
        LocalDate effect = issued.start().plusDays(30);

        BusinessException refused = refusal(issued, () -> lifecycle.cancel(AGENT, policy.id(), ANY, effect,
                CancellationReason.NON_PAYMENT, null));
        assertThat(refused.code()).isEqualTo(ErrorCode.DELEGATION_EXCEEDED);
        assertThat(issued.as(() -> ledger.transactions(policy.id()))).hasSize(1);
        delegate(issued.fixtures().tenant, "agent", false);
        assertThat(refusal(issued, () -> lifecycle.suspend(AGENT, policy.id(), ANY, effect,
                SuspensionReason.UNPAID_PREMIUM, null)).code()).isEqualTo(ErrorCode.DELEGATION_EXCEEDED);

        Policy cancelled = issued.as(() -> lifecycle.cancel(ADMIN, policy.id(), ANY, effect,
                CancellationReason.NON_PAYMENT, null));

        assertThat(cancelled.version()).isEqualTo(policy.version() + 1);
        assertThat(issued.as(() -> ledger.transactions(policy.id())).getLast().refund()).isEqualByComparingTo("0");
    }

    @Test
    void le_pouvoir_de_resiliation_ouvre_les_motifs_de_l_assureur() {
        Issued issued = issued();
        delegate(issued.fixtures().tenant, "agent", true);
        LocalDate effect = issued.start().plusDays(30);

        issued.as(() -> lifecycle.suspend(AGENT, issued.policy().id(), ANY, effect, SuspensionReason.UNPAID_PREMIUM,
                null));

        assertThat(issued.as(() -> ledger.transactions(issued.policy().id())).getLast())
                .extracting(PolicyTransaction::type, PolicyTransaction::reason)
                .containsExactly(PolicyTransactionType.SUSPENSION, "UNPAID_PREMIUM");
    }

    @Test
    void suspendre_puis_remettre_en_vigueur_emet_une_nouvelle_attestation() {
        Issued issued = issued();
        Policy policy = issued.policy();
        LocalDate suspension = issued.start().plusDays(10);
        LocalDate reinstatement = suspension.plusDays(20);
        Attestation first = attestation(issued);

        Policy suspended = issued.as(() -> lifecycle.suspend(AGENT, policy.id(), ANY, suspension,
                SuspensionReason.VEHICLE_IMMOBILISED, "Garage Kaloum"));
        Policy reinstated = issued.as(() -> lifecycle.reinstate(AGENT, policy.id(), ANY, reinstatement, true));

        LocalDate endsOn = policy.endsOn().plusDays(20);
        assertThat(suspended.endsOn()).isEqualTo(policy.endsOn());
        assertThat(reinstated.endsOn()).isEqualTo(endsOn);
        assertThat(reinstated.version()).isEqualTo(policy.version() + 2);
        assertThat(issued.as(() -> ledger.currentSegments(policy.id()))).containsExactly(
                new Segment(PolicyStatus.IN_FORCE, issued.start(), suspension),
                new Segment(PolicyStatus.SUSPENDED, suspension, reinstatement),
                new Segment(PolicyStatus.IN_FORCE, reinstatement, endsOn.plusDays(1)));
        assertThat(issued.as(() -> ledger.transactions(policy.id())))
                .extracting(PolicyTransaction::type, PolicyTransaction::endsOn).containsExactly(
                        tuple(PolicyTransactionType.NEW_BUSINESS, policy.endsOn()),
                        tuple(PolicyTransactionType.SUSPENSION, policy.endsOn()),
                        tuple(PolicyTransactionType.REINSTATEMENT, endsOn));
        Attestation former = issued.as(() -> attestations.find(AGENT, first.id()));
        assertThat(former.revokedAt()).isEqualTo(midnight(suspension));
        Attestation renewed = attestation(issued);
        assertThat(renewed.id()).isNotEqualTo(first.id());
        assertThat(renewed.startsAt()).isEqualTo(midnight(reinstatement));
        assertThat(renewed.endsOn()).isEqualTo(endsOn);
        assertThat(renewed.holder()).isEqualTo(first.holder());
        assertThat(renewed.revokedAt()).isNull();
        assertThat(issued.as(() -> policies.history(AGENT, policy.id()))).extracting(AuditEntry::action)
                .contains("policy.suspended", "policy.reinstated");
    }

    @Test
    void remettre_en_vigueur_un_contrat_qui_n_est_pas_suspendu_409() {
        Issued issued = issued();

        BusinessException refused = refusal(issued, () -> lifecycle.reinstate(AGENT, issued.policy().id(), ANY,
                issued.start().plusDays(5), false));

        assertThat(refused.code()).isEqualTo(ErrorCode.INVALID_STATE_TRANSITION);
    }

    @Test
    void date_hors_de_la_periode_refusee_400() {
        Issued issued = issued();
        Policy policy = issued.policy();

        for (LocalDate outside : List.of(issued.start().minusDays(1), policy.endsOn().plusDays(1))) {
            BusinessException refused = refusal(issued, () -> lifecycle.cancel(AGENT, policy.id(), ANY, outside,
                    CancellationReason.VEHICLE_SOLD, null));
            assertThat(refused.code()).isEqualTo(ErrorCode.VALIDATION_FAILED);
            assertThat(refused.violations()).extracting(violation -> violation.pointer()).containsExactly(
                    "/effectiveOn");
        }
        assertThat(issued.as(() -> ledger.transactions(policy.id()))).hasSize(1);
    }

    @Test
    void if_match_perime_refuse_412() {
        Issued issued = issued();
        Policy policy = issued.policy();
        LongConsumer stale = version -> {
            if (version != policy.version()) {
                throw new BusinessException(ErrorCode.PRECONDITION_FAILED,
                        com.skyrocket.kernel.error.LocalizedMessage.of("Version périmée.", "Stale version."));
            }
        };
        issued.as(() -> lifecycle.suspend(AGENT, policy.id(), ANY, issued.start().plusDays(5),
                SuspensionReason.VEHICLE_IMMOBILISED, null));

        assertThat(refusal(issued, () -> lifecycle.cancel(AGENT, policy.id(), stale, issued.start().plusDays(30),
                CancellationReason.VEHICLE_SOLD, null)).code()).isEqualTo(ErrorCode.PRECONDITION_FAILED);
    }

    @Test
    void deux_resiliations_simultanees_une_seule_aboutit() throws Exception {
        Issued issued = issued();
        Policy policy = issued.policy();
        long read = policy.version();
        LongConsumer sameVersion = version -> {
            if (version != read) {
                throw new BusinessException(ErrorCode.PRECONDITION_FAILED,
                        com.skyrocket.kernel.error.LocalizedMessage.of("Version périmée.", "Stale version."));
            }
        };
        Supplier<Optional<Throwable>> cancel = () -> {
            try {
                issued.as(() -> lifecycle.cancel(AGENT, policy.id(), sameVersion, issued.start().plusDays(30),
                        CancellationReason.VEHICLE_SOLD, null));
                return Optional.empty();
            } catch (RuntimeException e) {
                return Optional.of(e);
            }
        };

        CompletableFuture<Optional<Throwable>> first = CompletableFuture.supplyAsync(cancel);
        CompletableFuture<Optional<Throwable>> second = CompletableFuture.supplyAsync(cancel);
        List<Optional<Throwable>> outcomes = List.of(first.get(30, TimeUnit.SECONDS), second.get(30, TimeUnit.SECONDS));

        assertThat(outcomes).filteredOn(Optional::isEmpty).hasSize(1);
        assertThat(outcomes).filteredOn(Optional::isPresent).singleElement()
                .satisfies(failure -> assertThat(failure.orElseThrow()).isInstanceOfSatisfying(BusinessException.class,
                        refused -> assertThat(refused.code()).isEqualTo(ErrorCode.PRECONDITION_FAILED)));
        assertThat(issued.as(() -> ledger.transactions(policy.id()))).hasSize(2);
        assertThat(issued.as(() -> ledger.currentSegments(policy.id())))
                .filteredOn(segment -> segment.status() == PolicyStatus.CANCELLED).hasSize(1);
    }

    @Test
    void courtier_refuse_403() {
        Issued issued = issued();
        LocalDate effect = issued.start().plusDays(30);

        assertThat(refusal(issued, () -> lifecycle.cancel(BROKER, issued.policy().id(), ANY, effect,
                CancellationReason.VEHICLE_SOLD, null)).code()).isEqualTo(ErrorCode.ACCESS_DENIED);
        assertThat(refusal(issued, () -> lifecycle.simulateCancellation(BROKER, issued.policy().id(), effect,
                CancellationReason.VEHICLE_SOLD)).code()).isEqualTo(ErrorCode.ACCESS_DENIED);
    }
}
