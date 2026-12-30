package com.skyrocket.core.policy;

import static com.skyrocket.core.billing.BillingFixtures.ADMIN;
import static com.skyrocket.core.billing.BillingFixtures.AGENT;
import static com.skyrocket.core.billing.BillingFixtures.ANY;
import static com.skyrocket.core.billing.BillingFixtures.BROKER;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

import com.skyrocket.core.attestation.Attestation;
import com.skyrocket.core.attestation.AttestationStatus;
import com.skyrocket.core.attestation.Attestations;
import com.skyrocket.core.billing.BillingFixtures;
import com.skyrocket.core.billing.CashDesk;
import com.skyrocket.core.billing.PaymentInput;
import com.skyrocket.core.billing.PaymentService;
import com.skyrocket.core.document.StoredDocument;
import com.skyrocket.core.messaging.internal.MemoryMessageBox;
import com.skyrocket.core.quote.Quote;
import com.skyrocket.core.quote.QuoteService;
import com.skyrocket.core.support.IntegrationTest;
import com.skyrocket.core.support.OwnerDatabase;
import com.skyrocket.kernel.error.BusinessException;
import com.skyrocket.kernel.error.ErrorCode;
import com.skyrocket.kernel.error.LocalizedMessage;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.LongConsumer;
import java.util.function.Supplier;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** Annulation du contrat et duplicata (§5.6, §5.9) : simulation, erreur d'émission, nullité, documents. */
class PolicyAnnulmentTest extends IntegrationTest {

    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("dd/MM/yyyy");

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

    /** Délégation personnelle approuvée sur AUTO-PART-GN, avec le pouvoir de résilier. */
    private static void delegateCancelPower(UUID tenant, String username) {
        OwnerDatabase.execute(
                """
                insert into org.delegation (tenant_id, holder_type, holder, valid_from, powers, status, proposed_by,
                                            decided_by, decided_at)
                values ('%s', 'USER', '%s', date '2026-01-01',
                        '{"products": ["AUTO-PART-GN"], "maxSumInsured": null, "maxDiscountPercent": "0",
                          "referralLevel": 0, "canIssue": true, "canCancel": true, "maxClaimPayment": "0"}',
                        'APPROVED', 'adm', 'adm2', now())
                """.formatted(tenant, username));
    }

    private static BusinessException refusal(Issued issued, Supplier<?> action) {
        Throwable thrown = catchThrowable(() -> issued.as(action));
        assertThat(thrown).isInstanceOf(BusinessException.class);
        return (BusinessException) thrown;
    }

    private Attestation attestation(Issued issued) {
        return issued.as(() -> attestations.forPolicy(AGENT, issued.policy().id())).orElseThrow();
    }

    private StoredDocument document(Issued issued, UUID id) {
        return issued.as(() -> policies.documents(AGENT, issued.policy().id())).stream()
                .filter(document -> document.id().equals(id))
                .findFirst()
                .orElseThrow();
    }

    private String text(Issued issued, UUID documentId) {
        PolicyDocument read = issued.as(() -> policies.document(AGENT, issued.policy().id(), documentId));
        try (PDDocument pdf = Loader.loadPDF(read.content())) {
            return new PDFTextStripper().getText(pdf).replace('\u00A0', ' ');
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    @Test
    void la_simulation_d_annulation_ne_change_rien() {
        Issued issued = issued();
        Policy policy = issued.policy();
        Instant before = Instant.now();

        AnnulmentSimulation simulation = issued.as(() -> lifecycle.simulateAnnulment(AGENT, policy.id(),
                AnnulmentReason.ISSUANCE_ERROR));

        assertThat(simulation.reason()).isEqualTo(AnnulmentReason.ISSUANCE_ERROR);
        assertThat(simulation.refund()).isEqualByComparingTo(policy.total());
        assertThat(simulation.currency()).isEqualTo("GNF");
        assertThat(simulation.attestationRevokedAt()).isBetween(before, Instant.now());
        assertThat(simulation.statusAfter()).isEqualTo(PolicyStatus.VOID);
        assertThat(issued.as(() -> ledger.transactions(policy.id()))).hasSize(1);
        assertThat(attestation(issued).revokedAt()).isNull();
        assertThat(issued.as(() -> policies.find(AGENT, policy.id())).version()).isEqualTo(policy.version());
    }

    @Test
    void l_erreur_d_emission_avant_effet_rembourse_la_prime_ttc_et_annule_l_attestation() {
        Issued issued = issued();
        Policy policy = issued.policy();
        Instant before = Instant.now();

        Policy annulled = issued.as(() -> lifecycle.annul(AGENT, policy.id(), ANY, AnnulmentReason.ISSUANCE_ERROR,
                "Mauvais véhicule saisi"));

        assertThat(annulled.status()).isEqualTo(PolicyStatus.VOID);
        assertThat(annulled.version()).isEqualTo(policy.version() + 1);
        PolicyTransaction transaction = issued.as(() -> ledger.transactions(policy.id())).getLast();
        assertThat(transaction.type()).isEqualTo(PolicyTransactionType.ANNULMENT);
        assertThat(transaction.sequence()).isEqualTo(2);
        assertThat(transaction.effectiveOn()).isEqualTo(issued.start());
        assertThat(transaction.reason()).isEqualTo("ISSUANCE_ERROR");
        assertThat(transaction.note()).isEqualTo("Mauvais véhicule saisi");
        assertThat(transaction.refund()).isEqualByComparingTo(policy.total());
        assertThat(transaction.currency()).isEqualTo("GNF");
        assertThat(transaction.endsOn()).isEqualTo(policy.endsOn());
        assertThat(document(issued, transaction.documentId()).kind()).isEqualTo("ENDORSEMENT");
        assertThat(text(issued, transaction.documentId()))
                .contains("Annulation")
                .contains("Erreur d'émission")
                .contains("Remboursement de la prime")
                .contains("réputé n'avoir jamais produit d'effet");
        Attestation attestation = attestation(issued);
        assertThat(attestation.revokedAt()).isBetween(before, Instant.now());
        assertThat(issued.as(() -> attestations.statusNow(attestation))).isEqualTo(AttestationStatus.REVOKED);
        assertThat(issued.as(() -> lifecycle.coverage(AGENT, policy.id(), issued.start().plusDays(3), null))
                .status()).isEqualTo(PolicyStatus.VOID);
    }

    @Test
    void la_nullite_sans_pouvoir_est_refusee() {
        Issued issued = issued();
        Policy policy = issued.policy();

        assertThat(refusal(issued, () -> lifecycle.annul(AGENT, policy.id(), ANY, AnnulmentReason.NULLITY, null))
                .code()).isEqualTo(ErrorCode.DELEGATION_EXCEEDED);
        assertThat(issued.as(() -> ledger.transactions(policy.id()))).hasSize(1);
        delegateCancelPower(issued.fixtures().tenant, "agent");

        Policy annulled = issued.as(() -> lifecycle.annul(AGENT, policy.id(), ANY, AnnulmentReason.NULLITY,
                "Fausse déclaration sur l'usage"));

        assertThat(annulled.status()).isEqualTo(PolicyStatus.VOID);
        assertThat(issued.as(() -> ledger.transactions(policy.id())).getLast().refund()).isEqualByComparingTo("0");
    }

    @Test
    void la_nullite_d_un_contrat_resilie_a_date_future_annule_l_attestation_tout_de_suite() {
        Issued issued = issued();
        Policy policy = issued.policy();
        LocalDate effect = issued.start().plusDays(30);
        issued.as(() -> lifecycle.cancel(AGENT, policy.id(), ANY, effect, CancellationReason.VEHICLE_SOLD, null));
        assertThat(attestation(issued).revokedAt()).isEqualTo(effect.atStartOfDay(ZoneOffset.UTC).toInstant());
        long version = issued.as(() -> policies.find(AGENT, policy.id())).version();
        Instant before = Instant.now();

        Policy annulled = issued.as(() -> lifecycle.annul(ADMIN, policy.id(), ANY, AnnulmentReason.NULLITY, null));

        assertThat(annulled.version()).isEqualTo(version + 1);
        assertThat(annulled.status()).isEqualTo(PolicyStatus.VOID);
        Attestation attestation = attestation(issued);
        assertThat(attestation.revokedAt()).isBetween(before, Instant.now());
        assertThat(issued.as(() -> attestations.statusNow(attestation))).isEqualTo(AttestationStatus.REVOKED);
    }

    @Test
    void erreur_d_emission_refusee_apres_la_prise_d_effet() {
        BillingFixtures fixtures = BillingFixtures.withBank(quotes, box);
        Quote ready = fixtures.ready(LocalDate.now(ZoneOffset.UTC));
        fixtures.as(() -> desk.current(AGENT).orElseGet(() -> desk.open(AGENT, BigDecimal.ZERO)));
        fixtures.as(() -> payments.request(AGENT, ready.id(),
                new PaymentInput("CASH", null, null, null, "Mamadou Diallo")));
        Issued issued = new Issued(fixtures, fixtures.as(() -> policies.bind(AGENT, ready.id(), ANY)));

        BusinessException refused = refusal(issued, () -> lifecycle.annul(AGENT, issued.policy().id(), ANY,
                AnnulmentReason.ISSUANCE_ERROR, null));

        assertThat(refused.code()).isEqualTo(ErrorCode.INVALID_STATE_TRANSITION);
        assertThat(refused.detail().in("fr")).contains("Résiliez-le");
        assertThat(refusal(issued, () -> lifecycle.simulateAnnulment(AGENT, issued.policy().id(),
                AnnulmentReason.ISSUANCE_ERROR)).code()).isEqualTo(ErrorCode.INVALID_STATE_TRANSITION);
    }

    @Test
    void annulation_et_resiliation_concurrentes() throws Exception {
        Issued issued = issued();
        Policy policy = issued.policy();
        long read = policy.version();
        LongConsumer sameVersion = version -> {
            if (version != read) {
                throw new BusinessException(ErrorCode.PRECONDITION_FAILED,
                        LocalizedMessage.of("Version périmée.", "Stale version."));
            }
        };
        Supplier<Optional<Throwable>> annul = attempt(() -> issued.as(() -> lifecycle.annul(AGENT, policy.id(),
                sameVersion, AnnulmentReason.ISSUANCE_ERROR, null)));
        Supplier<Optional<Throwable>> cancel = attempt(() -> issued.as(() -> lifecycle.cancel(AGENT, policy.id(),
                sameVersion, issued.start().plusDays(30), CancellationReason.VEHICLE_SOLD, null)));

        CompletableFuture<Optional<Throwable>> first = CompletableFuture.supplyAsync(annul);
        CompletableFuture<Optional<Throwable>> second = CompletableFuture.supplyAsync(cancel);
        List<Optional<Throwable>> outcomes = List.of(first.get(30, TimeUnit.SECONDS), second.get(30, TimeUnit.SECONDS));

        assertThat(outcomes).filteredOn(Optional::isEmpty).hasSize(1);
        assertThat(outcomes).filteredOn(Optional::isPresent).singleElement()
                .satisfies(failure -> assertThat(failure.orElseThrow()).isInstanceOfSatisfying(BusinessException.class,
                        refused -> assertThat(refused.code()).isEqualTo(ErrorCode.PRECONDITION_FAILED)));
        assertThat(issued.as(() -> ledger.transactions(policy.id()))).hasSize(2);
    }

    private static Supplier<Optional<Throwable>> attempt(Runnable action) {
        return () -> {
            try {
                action.run();
                return Optional.empty();
            } catch (RuntimeException e) {
                return Optional.of(e);
            }
        };
    }

    @Test
    void le_duplicata_d_attestation_garde_numero_et_qr() {
        Issued issued = issued();
        Policy policy = issued.policy();
        Attestation original = attestation(issued);

        PolicyTransaction transaction = issued.as(() -> lifecycle.duplicate(AGENT, policy.id(),
                DuplicateDocument.ATTESTATION, DuplicateReason.LOST, "Perdue au marché"));

        assertThat(transaction.type()).isEqualTo(PolicyTransactionType.DUPLICATE);
        assertThat(transaction.duplicateOf()).isEqualTo(DuplicateDocument.ATTESTATION);
        assertThat(transaction.reason()).isEqualTo("LOST");
        assertThat(transaction.note()).isEqualTo("Perdue au marché");
        assertThat(transaction.effectiveOn()).isEqualTo(LocalDate.now(ZoneOffset.UTC));
        assertThat(transaction.refund()).isNull();
        StoredDocument duplicate = document(issued, transaction.documentId());
        assertThat(duplicate.kind()).isEqualTo("ATTESTATION_DUPLICATE");
        assertThat(duplicate.fileName()).contains(original.number()).contains("duplicata");
        assertThat(text(issued, duplicate.id()))
                .contains(original.number())
                .contains("Duplicata délivré le " + DAY.format(LocalDate.now(ZoneOffset.UTC)))
                .contains(issued.as(() -> attestations.verificationUrl(original)));
        // Même attestation : ni nouveau numéro, ni nouvelle adresse de vérification.
        assertThat(attestation(issued).id()).isEqualTo(original.id());
        assertThat(issued.as(() -> policies.find(AGENT, policy.id())))
                .satisfies(reread -> {
                    assertThat(reread.status()).isEqualTo(policy.status());
                    assertThat(reread.version()).isEqualTo(policy.version() + 1);
                });
    }

    @Test
    void pas_de_duplicata_d_une_attestation_annulee() {
        Issued issued = issued();
        Attestation attestation = attestation(issued);
        issued.as(() -> attestations.revoke(ADMIN, attestation.id(), ANY, "Attestation retirée"));

        BusinessException refused = refusal(issued, () -> lifecycle.duplicate(AGENT, issued.policy().id(),
                DuplicateDocument.ATTESTATION, DuplicateReason.STOLEN, null));

        assertThat(refused.code()).isEqualTo(ErrorCode.INVALID_STATE_TRANSITION);
        assertThat(issued.as(() -> ledger.transactions(issued.policy().id()))).hasSize(1);
    }

    @Test
    void duplicata_des_conditions_particulieres_d_un_contrat_resilie() {
        Issued issued = issued();
        Policy policy = issued.policy();
        issued.as(() -> lifecycle.cancel(AGENT, policy.id(), ANY, issued.start(), CancellationReason.INSURED_REQUEST,
                null));

        PolicyTransaction transaction = issued.as(() -> lifecycle.duplicate(AGENT, policy.id(),
                DuplicateDocument.POLICY_SCHEDULE, DuplicateReason.DAMAGED, null));

        StoredDocument duplicate = document(issued, transaction.documentId());
        assertThat(duplicate.kind()).isEqualTo("POLICY_SCHEDULE_DUPLICATE");
        assertThat(duplicate.fileName()).isEqualTo(policy.number() + "-conditions-particulieres-duplicata.pdf");
        assertThat(text(issued, duplicate.id()))
                .contains("Conditions particulières")
                .contains("Duplicata délivré le " + DAY.format(LocalDate.now(ZoneOffset.UTC)))
                .contains("Document détérioré")
                .contains(policy.number());
        assertThat(issued.as(() -> ledger.transactions(policy.id())))
                .extracting(PolicyTransaction::type)
                .containsExactly(PolicyTransactionType.NEW_BUSINESS, PolicyTransactionType.CANCELLATION,
                        PolicyTransactionType.DUPLICATE);
    }

    @Test
    void aucun_acte_sur_un_contrat_annule() {
        Issued issued = issued();
        Policy policy = issued.policy();
        issued.as(() -> lifecycle.annul(AGENT, policy.id(), ANY, AnnulmentReason.ISSUANCE_ERROR, null));
        Policy annulled = issued.as(() -> policies.find(AGENT, policy.id()));

        assertThat(issued.as(() -> lifecycle.allowedActions(AGENT, annulled))).isEmpty();
        assertThat(refusal(issued, () -> lifecycle.duplicate(AGENT, policy.id(), DuplicateDocument.POLICY_SCHEDULE,
                DuplicateReason.LOST, null)).code()).isEqualTo(ErrorCode.INVALID_STATE_TRANSITION);
        assertThat(refusal(issued, () -> lifecycle.cancel(AGENT, policy.id(), ANY, issued.start().plusDays(1),
                CancellationReason.VEHICLE_SOLD, null)).code()).isEqualTo(ErrorCode.INVALID_STATE_TRANSITION);
        assertThat(refusal(issued, () -> lifecycle.annul(ADMIN, policy.id(), ANY, AnnulmentReason.NULLITY, null))
                .code()).isEqualTo(ErrorCode.INVALID_STATE_TRANSITION);
    }

    @Test
    void les_gabarits_proposent_l_annulation_apres_la_resiliation() {
        Issued issued = issued();
        Policy policy = issued.policy();

        assertThat(issued.as(() -> lifecycle.allowedActions(AGENT, policy))).containsExactlyInAnyOrder(
                "simulateCancellation", "cancel", "suspend", "endorsePolicy", "preparePolicyRenewal",
                "declinePolicyRenewal", "simulateAnnulment", "annul", "issueDuplicate");
        issued.as(() -> lifecycle.cancel(AGENT, policy.id(), ANY, issued.start().plusDays(30),
                CancellationReason.VEHICLE_SOLD, null));
        Policy cancelled = issued.as(() -> policies.find(AGENT, policy.id()));

        assertThat(issued.as(() -> lifecycle.allowedActions(AGENT, cancelled))).containsExactlyInAnyOrder(
                "simulateAnnulment", "annul", "issueDuplicate");
        assertThat(issued.as(() -> lifecycle.allowedActions(BROKER, cancelled))).isEmpty();
    }

    @Test
    void courtier_refuse_403() {
        Issued issued = issued();
        UUID id = issued.policy().id();

        assertThat(refusal(issued, () -> lifecycle.annul(BROKER, id, ANY, AnnulmentReason.ISSUANCE_ERROR, null))
                .code()).isEqualTo(ErrorCode.ACCESS_DENIED);
        assertThat(refusal(issued, () -> lifecycle.simulateAnnulment(BROKER, id, AnnulmentReason.ISSUANCE_ERROR))
                .code()).isEqualTo(ErrorCode.ACCESS_DENIED);
        assertThat(refusal(issued, () -> lifecycle.duplicate(BROKER, id, DuplicateDocument.ATTESTATION,
                DuplicateReason.LOST, null)).code()).isEqualTo(ErrorCode.ACCESS_DENIED);
    }
}
