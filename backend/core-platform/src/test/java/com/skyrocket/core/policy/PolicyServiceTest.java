package com.skyrocket.core.policy;

import static com.skyrocket.core.billing.BillingFixtures.AGENT;
import static com.skyrocket.core.billing.BillingFixtures.ANY;
import static com.skyrocket.core.billing.BillingFixtures.BROKER;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

import com.skyrocket.core.attestation.Attestation;
import com.skyrocket.core.attestation.AttestationStatus;
import com.skyrocket.core.audit.AuditEntry;
import com.skyrocket.core.billing.BillingFixtures;
import com.skyrocket.core.billing.CashDesk;
import com.skyrocket.core.billing.Invoice;
import com.skyrocket.core.billing.InvoiceStatus;
import com.skyrocket.core.billing.Invoices;
import com.skyrocket.core.billing.PaymentInput;
import com.skyrocket.core.billing.PaymentRequest;
import com.skyrocket.core.billing.PaymentService;
import com.skyrocket.core.messaging.internal.MemoryMessageBox;
import com.skyrocket.core.org.Branding;
import com.skyrocket.core.product.studio.PublishedProducts;
import com.skyrocket.core.quote.Quote;
import com.skyrocket.core.quote.QuoteService;
import com.skyrocket.core.quote.QuoteStatus;
import com.skyrocket.core.support.IntegrationTest;
import com.skyrocket.kernel.error.BusinessException;
import com.skyrocket.kernel.error.ErrorCode;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** Émission du contrat (§5.1 étape 11, §5.4, §5.6) : depuis le devis prêt à émettre et payé, avec sa quittance. */
class PolicyServiceTest extends IntegrationTest {

    @Autowired
    PolicyService policies;

    @Autowired
    QuoteService quotes;

    @Autowired
    PaymentService payments;

    @Autowired
    CashDesk desk;

    @Autowired
    Invoices invoices;

    @Autowired
    MemoryMessageBox box;

    @Autowired
    Branding branding;

    private BillingFixtures fixtures() {
        return BillingFixtures.withBank(quotes, box);
    }

    /** Prime encaissée en espèces par l'agent, dans sa caisse (ouverte au besoin) : la demande naît confirmée. */
    private PaymentRequest paidInCash(BillingFixtures fixtures, Quote quote) {
        fixtures.as(() -> desk.current(AGENT).orElseGet(() -> desk.open(AGENT, BigDecimal.ZERO)));
        return fixtures.as(() -> payments.request(AGENT, quote.id(),
                new PaymentInput("CASH", null, null, null, "Mamadou Diallo")));
    }

    private static BusinessException refusal(BillingFixtures fixtures, Supplier<?> action) {
        Throwable thrown = catchThrowable(() -> fixtures.as(action));
        assertThat(thrown).isInstanceOf(BusinessException.class);
        return (BusinessException) thrown;
    }

    private static int year() {
        return LocalDate.now(ZoneOffset.UTC).getYear();
    }

    @Test
    void l_agent_emet_le_contrat_d_un_devis_paye() {
        BillingFixtures fixtures = fixtures();
        Quote ready = fixtures.ready();
        PaymentRequest payment = paidInCash(fixtures, ready);

        Policy policy = fixtures.as(() -> policies.bind(AGENT, ready.id(), ANY));

        assertThat(policy.number()).isEqualTo("POL-%d-000001".formatted(year()));
        assertThat(policy.quoteId()).isEqualTo(ready.id());
        assertThat(policy.quoteReference()).isEqualTo(ready.reference());
        assertThat(policy.partyId()).isEqualTo(fixtures.party);
        assertThat(policy.partyName()).isEqualTo("Mamadou DIALLO");
        assertThat(policy.productCode()).isEqualTo(PublishedProducts.AUTO);
        assertThat(policy.versionNumber()).isEqualTo(PublishedProducts.AUTO_VERSION);
        assertThat(policy.plan()).isEqualTo("TIERS");
        assertThat(policy.inputs()).isEqualTo(ready.inputs());
        assertThat(policy.price()).isEqualTo(ready.price());
        assertThat(policy.startsAt()).isEqualTo(ready.effectiveDate().atStartOfDay(ZoneOffset.UTC).toInstant());
        assertThat(policy.endsOn())
                .isEqualTo(ready.effectiveDate().plusMonths(ready.price().termMonths()).minusDays(1));
        assertThat(policy.status()).isEqualTo(PolicyStatus.IN_FORCE);
        assertThat(policy.effectiveStatus(LocalDate.now(ZoneOffset.UTC))).isEqualTo(PolicyStatus.IN_FORCE);
        assertThat(policy.effectiveStatus(policy.endsOn().plusDays(1))).isEqualTo(PolicyStatus.EXPIRED);
        assertThat(policy.issuedBy()).isEqualTo("agent");
        assertThat(policy.paymentRequestId()).isEqualTo(payment.id());

        Quote bound = fixtures.as(() -> quotes.find(AGENT, ready.id()));
        assertThat(bound.status()).isEqualTo(QuoteStatus.BOUND);
        assertThat(bound.binding().policyId()).isEqualTo(policy.id());
        assertThat(bound.binding().policyNumber()).isEqualTo(policy.number());
        assertThat(bound.binding().boundBy()).isEqualTo("agent");
        assertThat(fixtures.as(() -> quotes.allowedActions(AGENT, bound))).isEmpty();

        List<Invoice> issued = fixtures.as(() -> invoices.forSubject("POLICY", policy.id()));
        assertThat(issued).singleElement().satisfies(invoice -> {
            assertThat(invoice.number()).isEqualTo("QUI-%d-000001".formatted(year()));
            assertThat(invoice.subjectLabel()).isEqualTo(policy.number());
            assertThat(invoice.status()).isEqualTo(InvoiceStatus.PAID);
            assertThat(invoice.instalment()).isEqualTo(1);
            assertThat(invoice.total()).isEqualByComparingTo(payment.amount());
            assertThat(invoice.netPremium().add(invoice.policyFee()).add(invoice.taxes()).add(invoice.rounding()))
                    .isEqualByComparingTo(invoice.total());
            assertThat(invoice.paymentRequestId()).isEqualTo(payment.id());
            assertThat(invoice.paymentReference()).isEqualTo(payment.reference());
            assertThat(invoice.paymentMethod()).isEqualTo("CASH");
            assertThat(invoice.transactionId()).isEqualTo(payment.transactionId());
            assertThat(invoice.paidAt()).isEqualTo(payment.confirmedAt());
        });
        assertThat(fixtures.as(() -> policies.history(AGENT, policy.id())))
                .extracting(AuditEntry::action).contains("policy.issued");
        assertThat(fixtures.as(() -> policies.find(BROKER, policy.id()))).isEqualTo(policy);
    }

    @Test
    void l_emission_delivre_l_attestation_avec_la_plaque() {
        BillingFixtures fixtures = BillingFixtures.withQuestionnaire(quotes, box, "RC-4521-AB");
        Quote ready = fixtures.ready();
        paidInCash(fixtures, ready);

        Policy policy = fixtures.as(() -> policies.bind(AGENT, ready.id(), ANY));

        Attestation attestation = fixtures.as(() -> policies.attestation(BROKER, policy.id())).orElseThrow();
        assertThat(attestation.number()).isEqualTo("ATT-%d-000001".formatted(year()));
        assertThat(attestation.policyId()).isEqualTo(policy.id());
        assertThat(attestation.policyNumber()).isEqualTo(policy.number());
        assertThat(attestation.holder()).isEqualTo("Mamadou DIALLO");
        assertThat(attestation.plate()).isEqualTo("RC-4521-AB");
        assertThat(attestation.product()).isEqualTo("Auto Particulier Guinée");
        assertThat(attestation.startsAt()).isEqualTo(policy.startsAt());
        assertThat(attestation.endsOn()).isEqualTo(policy.endsOn());
        assertThat(attestation.insurer()).isEqualTo(fixtures.as(() -> branding.current().displayName()));
        assertThat(attestation.issuedBy()).isEqualTo("agent");
        assertThat(attestation.issuedAt()).isEqualTo(policy.issuedAt());
        assertThat(fixtures.as(() -> policies.history(AGENT, policy.id()))).filteredOn(entry ->
                entry.action().equals("policy.issued")).singleElement().satisfies(entry ->
                assertThat(entry.details()).containsEntry("attestation", attestation.number()));
    }

    @Test
    void sans_immatriculation_l_attestation_est_delivree_sans_plaque() {
        BillingFixtures fixtures = fixtures();
        Quote ready = fixtures.ready();
        paidInCash(fixtures, ready);

        Policy policy = fixtures.as(() -> policies.bind(AGENT, ready.id(), ANY));

        Attestation attestation = fixtures.as(() -> policies.attestation(AGENT, policy.id())).orElseThrow();
        assertThat(attestation.plate()).isNull();
        assertThat(attestation.status(Instant.now())).isEqualTo(AttestationStatus.NOT_YET_VALID);
        assertThat(attestation.status(policy.startsAt())).isEqualTo(AttestationStatus.VALID);
    }

    @Test
    void l_emission_attend_les_pieces_obligatoires() {
        BillingFixtures fixtures = fixtures();
        Quote accepted = fixtures.accepted();
        Quote ready = fixtures.as(() -> quotes.finalCheck(AGENT, accepted.id(), ANY));
        paidInCash(fixtures, ready);

        BusinessException refused = refusal(fixtures, () -> policies.bind(AGENT, ready.id(), ANY));

        assertThat(refused.code()).isEqualTo(ErrorCode.DOCUMENTS_INCOMPLETE);
        assertThat(refused.detail().fr()).isEqualTo("Pièces à valider avant l'émission du devis " + ready.reference()
                + " : Pièce d'identité, Permis de conduire, Carte grise.");
        assertThat(fixtures.as(() -> quotes.find(AGENT, ready.id())).status()).isEqualTo(QuoteStatus.READY_TO_BIND);
    }

    @Test
    void sans_paiement_confirme_409_payment_required() {
        BillingFixtures fixtures = fixtures();
        Quote ready = fixtures.ready();

        assertThat(refusal(fixtures, () -> policies.bind(AGENT, ready.id(), ANY)).code())
                .isEqualTo(ErrorCode.PAYMENT_REQUIRED);

        fixtures.as(() -> payments.request(AGENT, ready.id(),
                new PaymentInput("CHEQUE", null, "0012345", "Ecobank Guinée", null)));
        assertThat(refusal(fixtures, () -> policies.bind(AGENT, ready.id(), ANY)).code())
                .isEqualTo(ErrorCode.PAYMENT_REQUIRED);
        assertThat(fixtures.as(() -> quotes.find(AGENT, ready.id())).status()).isEqualTo(QuoteStatus.READY_TO_BIND);
        assertThat(fixtures.as(() -> policies.list(AGENT, new PolicyFilter(null, ready.id()), 10, null))).isEmpty();
    }

    @Test
    void un_paiement_apres_la_date_d_effet_decale_le_debut() {
        BillingFixtures fixtures = fixtures();
        LocalDate today = LocalDate.now(ZoneOffset.UTC);
        Quote ready = fixtures.ready(today);
        PaymentRequest payment = paidInCash(fixtures, ready);

        Policy policy = fixtures.as(() -> policies.bind(AGENT, ready.id(), ANY));

        assertThat(policy.startsAt()).isEqualTo(payment.confirmedAt());
        assertThat(policy.startsAt()).isAfter(today.atStartOfDay(ZoneOffset.UTC).toInstant());
        assertThat(policy.endsOn()).isEqualTo(today.plusMonths(ready.price().termMonths()).minusDays(1));
    }

    @Test
    void le_courtier_ne_peut_pas_emettre() {
        BillingFixtures fixtures = fixtures();
        Quote ready = fixtures.ready();
        paidInCash(fixtures, ready);

        assertThat(refusal(fixtures, () -> policies.bind(BROKER, ready.id(), ANY)).code())
                .isEqualTo(ErrorCode.ACCESS_DENIED);
        assertThat(fixtures.as(() -> quotes.find(AGENT, ready.id())).status()).isEqualTo(QuoteStatus.READY_TO_BIND);
    }

    @Test
    void un_devis_converti_ne_s_emet_pas_deux_fois() {
        BillingFixtures fixtures = fixtures();
        Quote ready = fixtures.ready();
        paidInCash(fixtures, ready);
        fixtures.as(() -> policies.bind(AGENT, ready.id(), ANY));

        BusinessException again = refusal(fixtures, () -> policies.bind(AGENT, ready.id(), ANY));

        assertThat(again.code()).isEqualTo(ErrorCode.INVALID_STATE_TRANSITION);
        assertThat(again.detail().in("fr")).contains("converti en contrat");
    }

    @Test
    void deux_emissions_simultanees_ne_creent_qu_un_contrat() throws Exception {
        BillingFixtures fixtures = fixtures();
        Quote ready = fixtures.ready();
        paidInCash(fixtures, ready);
        Supplier<Optional<Throwable>> bind = () -> {
            try {
                fixtures.as(() -> policies.bind(AGENT, ready.id(), ANY));
                return Optional.empty();
            } catch (RuntimeException e) {
                return Optional.of(e);
            }
        };

        CompletableFuture<Optional<Throwable>> first = CompletableFuture.supplyAsync(bind);
        CompletableFuture<Optional<Throwable>> second = CompletableFuture.supplyAsync(bind);
        List<Optional<Throwable>> outcomes = List.of(first.get(30, TimeUnit.SECONDS), second.get(30, TimeUnit.SECONDS));

        assertThat(outcomes).filteredOn(Optional::isEmpty).hasSize(1);
        assertThat(outcomes).filteredOn(Optional::isPresent).singleElement()
                .satisfies(failure -> assertThat(failure.orElseThrow()).isInstanceOfSatisfying(BusinessException.class,
                        refused -> assertThat(refused.code()).isEqualTo(ErrorCode.INVALID_STATE_TRANSITION)));
        List<PolicySummary> issued = fixtures.as(() -> policies.list(AGENT, new PolicyFilter(null, ready.id()), 10,
                null));
        assertThat(issued).hasSize(1);
        assertThat(fixtures.as(() -> invoices.forSubject("POLICY", issued.getFirst().id()))).hasSize(1);
    }

    @Test
    void les_numeros_de_contrat_et_de_quittance_se_suivent_par_annee() {
        BillingFixtures fixtures = fixtures();
        Quote first = fixtures.ready();
        paidInCash(fixtures, first);
        Quote second = fixtures.ready();
        paidInCash(fixtures, second);
        BillingFixtures elsewhere = fixtures();
        Quote other = elsewhere.ready();
        paidInCash(elsewhere, other);

        Policy one = fixtures.as(() -> policies.bind(AGENT, first.id(), ANY));
        Policy two = fixtures.as(() -> policies.bind(AGENT, second.id(), ANY));
        Policy alone = elsewhere.as(() -> policies.bind(AGENT, other.id(), ANY));

        assertThat(List.of(one.number(), two.number(), alone.number())).containsExactly(
                "POL-%d-000001".formatted(year()), "POL-%d-000002".formatted(year()), "POL-%d-000001".formatted(year()));
        assertThat(fixtures.as(() -> invoices.forSubject("POLICY", two.id()))).singleElement()
                .extracting(Invoice::number).isEqualTo("QUI-%d-000002".formatted(year()));
        assertThat(fixtures.as(() -> policies.list(AGENT, new PolicyFilter(fixtures.party, null), 10, null)))
                .extracting(PolicySummary::number).containsExactly(two.number(), one.number());
        assertThat(fixtures.as(() -> policies.list(AGENT, new PolicyFilter(fixtures.party, null), 1, null)))
                .extracting(PolicySummary::number).containsExactly(two.number());
        assertThat(fixtures.as(() -> policies.list(AGENT, new PolicyFilter(fixtures.party, null), 10,
                two.id().toString()))).extracting(PolicySummary::number).containsExactly(one.number());
    }
}
