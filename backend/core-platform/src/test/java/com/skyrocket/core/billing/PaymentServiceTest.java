package com.skyrocket.core.billing;

import static com.skyrocket.core.billing.BillingFixtures.ADMIN;
import static com.skyrocket.core.billing.BillingFixtures.AGENT;
import static com.skyrocket.core.billing.BillingFixtures.ANY;
import static com.skyrocket.core.billing.BillingFixtures.BROKER;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.assertj.core.api.Assertions.tuple;

import com.skyrocket.core.billing.internal.SimulatorGateway;
import com.skyrocket.core.messaging.internal.MemoryMessageBox;
import com.skyrocket.core.quote.Quote;
import com.skyrocket.core.quote.QuoteFixtures;
import com.skyrocket.core.quote.QuoteService;
import com.skyrocket.core.support.IntegrationTest;
import com.skyrocket.kernel.error.BusinessException;
import com.skyrocket.kernel.error.ErrorCode;
import com.skyrocket.kernel.error.FieldViolation;
import java.time.Duration;
import java.util.function.Supplier;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** Demandes de paiement d'un devis prêt à émettre (§5.4) : montant, payeur, compte marchand, une demande active. */
class PaymentServiceTest extends IntegrationTest {

    @Autowired
    PaymentService payments;

    @Autowired
    QuoteService quotes;

    @Autowired
    MemoryMessageBox box;

    @Autowired
    SimulatorGateway simulator;

    @AfterEach
    void restore() {
        simulator.simulateOutage(false);
    }

    private BusinessException refusal(BillingFixtures fixtures, Supplier<?> action) {
        Throwable thrown = catchThrowable(() -> fixtures.as(action));
        assertThat(thrown).isInstanceOf(BusinessException.class);
        return (BusinessException) thrown;
    }

    @Test
    void la_proposition_liste_les_moyens_selon_les_comptes() {
        BillingFixtures both = BillingFixtures.withBank(quotes, box);
        Quote ready = both.ready();
        BillingFixtures bankOnly = BillingFixtures.withoutMerchant(quotes, box);
        BillingFixtures.bank(bankOnly.tenant);
        Quote bankReady = bankOnly.ready();

        PaymentService.Proposal all = both.as(() -> payments.proposal(AGENT, ready.id())).orElseThrow();
        PaymentService.Proposal offline = bankOnly.as(() -> payments.proposal(AGENT, bankReady.id())).orElseThrow();

        assertThat(all.methods()).extracting(PaymentService.MethodOffer::method)
                .containsExactly("ORANGE_MONEY", "CASH", "BANK_TRANSFER", "CHEQUE");
        assertThat(all.methods().get(1).merchant()).isEqualTo(OfflinePaymentTest.BANK);
        assertThat(offline.methods()).extracting(PaymentService.MethodOffer::method)
                .containsExactly("CASH", "BANK_TRANSFER", "CHEQUE");
        assertThat(refusal(bankOnly, () -> payments.request(AGENT, bankReady.id(), PaymentInput.mobile(bankOnly.phone)))
                .code()).isEqualTo(ErrorCode.MERCHANT_ACCOUNT_MISSING);
    }

    @Test
    void l_agent_demande_le_paiement_de_la_premiere_echeance() {
        BillingFixtures fixtures = BillingFixtures.withMerchant(quotes, box);
        Quote ready = fixtures.ready();
        var schedule = ready.price().schedule();
        java.math.BigDecimal due = schedule.isEmpty() ? ready.total() : schedule.getFirst().amount();

        PaymentService.Proposal proposal = fixtures.as(() -> payments.proposal(AGENT, ready.id())).orElseThrow();
        assertThat(proposal.amount()).isEqualByComparingTo(due);
        assertThat(proposal.currency()).isEqualTo("GNF");
        assertThat(proposal.instalment()).isEqualTo(1);
        assertThat(proposal.instalments()).isEqualTo(Math.max(1, schedule.size()));
        assertThat(proposal.payerPhone()).isEqualTo(fixtures.phone);
        assertThat(proposal.methods()).containsExactly(new PaymentService.MethodOffer("ORANGE_MONEY",
                new MerchantAccount("ORANGE_MONEY", "DISTRIBUTOR", "SkyRocket Insurance", "OM-MERCHANT-TEST-01")));

        PaymentRequest request = fixtures.as(() -> payments.request(AGENT, ready.id(), PaymentInput.mobile(fixtures.phone)));

        assertThat(request.reference()).matches("^PAI-[0-9A-HJKMNP-TV-Z]{10}$");
        assertThat(request.status()).isEqualTo(PaymentStatus.PENDING);
        assertThat(request.subjectType()).isEqualTo("QUOTE");
        assertThat(request.subjectId()).isEqualTo(ready.id());
        assertThat(request.subjectLabel()).isEqualTo(ready.reference());
        assertThat(request.amount()).isEqualByComparingTo(proposal.amount());
        assertThat(request.currency()).isEqualTo("GNF");
        assertThat(request.method()).isEqualTo("ORANGE_MONEY");
        assertThat(request.provider()).isEqualTo("simulator");
        assertThat(request.payerPhone()).isEqualTo(fixtures.phone);
        assertThat(request.merchant()).isEqualTo(proposal.methods().getFirst().merchant());
        assertThat(request.createdBy()).isEqualTo("agent");
        assertThat(request.notifiedAt()).isNotNull();
        assertThat(Duration.between(request.createdAt(), request.expiresAt())).isEqualTo(Duration.ofMinutes(15));
        assertThat(simulator.payment(request.reference()).orElseThrow())
                .extracting(SimulatorGateway.SimulatedPayment::phone, SimulatorGateway.SimulatedPayment::state)
                .containsExactly(fixtures.phone, "PENDING");
        assertThat(QuoteFixtures.auditActions(fixtures.tenant)).contains("payment.requested:" + request.reference());
        assertThat(fixtures.as(() -> payments.allowedActions(AGENT, request))).containsExactlyInAnyOrder("cancel", "check");
        assertThat(fixtures.as(() -> payments.proposal(AGENT, ready.id()))).isEmpty();
        assertThat(fixtures.as(() -> payments.list(BROKER, ready.id()))).extracting(PaymentRequest::reference)
                .containsExactly(request.reference());
    }

    @Test
    void le_courtier_ne_demande_pas_de_paiement() {
        BillingFixtures fixtures = BillingFixtures.withMerchant(quotes, box);
        Quote ready = fixtures.ready();

        assertThat(fixtures.as(() -> payments.proposal(BROKER, ready.id()))).isEmpty();
        assertThat(refusal(fixtures, () -> payments.request(BROKER, ready.id(), PaymentInput.mobile(fixtures.phone))).code())
                .isEqualTo(ErrorCode.ACCESS_DENIED);
        PaymentRequest request = fixtures.as(() -> payments.request(ADMIN, ready.id(), PaymentInput.mobile(fixtures.phone)));
        assertThat(fixtures.as(() -> payments.allowedActions(BROKER, request))).isEmpty();
        assertThat(refusal(fixtures, () -> payments.cancel(BROKER, request.id(), ANY)).code())
                .isEqualTo(ErrorCode.ACCESS_DENIED);
    }

    @Test
    void un_devis_non_pret_n_a_pas_de_demande() {
        BillingFixtures fixtures = BillingFixtures.withMerchant(quotes, box);
        Quote accepted = fixtures.accepted();

        assertThat(fixtures.as(() -> payments.proposal(AGENT, accepted.id()))).isEmpty();
        assertThat(refusal(fixtures, () -> payments.request(AGENT, accepted.id(), PaymentInput.mobile(fixtures.phone)))
                .code()).isEqualTo(ErrorCode.INVALID_STATE_TRANSITION);
        assertThat(fixtures.as(() -> payments.list(AGENT, accepted.id()))).isEmpty();
    }

    @Test
    void une_seule_demande_active_par_devis() {
        BillingFixtures fixtures = BillingFixtures.withMerchant(quotes, box);
        Quote ready = fixtures.ready();
        PaymentRequest first = fixtures.as(() -> payments.request(AGENT, ready.id(), PaymentInput.mobile(fixtures.phone)));

        assertThat(refusal(fixtures, () -> payments.request(AGENT, ready.id(), PaymentInput.mobile(fixtures.phone))).code())
                .isEqualTo(ErrorCode.INVALID_STATE_TRANSITION);

        fixtures.as(() -> payments.cancel(AGENT, first.id(), ANY));
        PaymentRequest second = fixtures.as(() -> payments.request(AGENT, ready.id(), PaymentInput.mobile(fixtures.phone)));
        assertThat(second.reference()).isNotEqualTo(first.reference());
        assertThat(fixtures.as(() -> payments.list(AGENT, ready.id()))).extracting(PaymentRequest::reference)
                .containsExactly(second.reference(), first.reference());
    }

    @Test
    void une_demande_echue_se_lit_expiree_et_libere_le_devis() {
        BillingFixtures fixtures = BillingFixtures.withMerchant(quotes, box);
        Quote ready = fixtures.ready();
        PaymentRequest first = fixtures.as(() -> payments.request(AGENT, ready.id(), PaymentInput.mobile(fixtures.phone)));
        BillingFixtures.expire(first);

        PaymentRequest read = fixtures.as(() -> payments.find(AGENT, first.id()));
        assertThat(read.effectiveStatus(java.time.Instant.now())).isEqualTo(PaymentStatus.EXPIRED);
        assertThat(fixtures.as(() -> payments.allowedActions(AGENT, read))).isEmpty();
        assertThat(fixtures.as(() -> payments.proposal(AGENT, ready.id()))).isPresent();

        PaymentRequest second = fixtures.as(() -> payments.request(AGENT, ready.id(), PaymentInput.mobile(fixtures.phone)));

        assertThat(second.status()).isEqualTo(PaymentStatus.PENDING);
        PaymentRequest expired = fixtures.as(() -> payments.find(AGENT, first.id()));
        assertThat(expired.status()).isEqualTo(PaymentStatus.EXPIRED);
        assertThat(expired.expiredAt()).isNotNull();
        assertThat(QuoteFixtures.auditActions(fixtures.tenant)).contains("payment.expired:" + first.reference());
    }

    @Test
    void sans_compte_marchand_409() {
        BillingFixtures fixtures = BillingFixtures.withoutMerchant(quotes, box);
        Quote ready = fixtures.ready();

        assertThat(fixtures.as(() -> payments.proposal(AGENT, ready.id()))).isEmpty();
        assertThat(refusal(fixtures, () -> payments.request(AGENT, ready.id(), PaymentInput.mobile(fixtures.phone))).code())
                .isEqualTo(ErrorCode.MERCHANT_ACCOUNT_MISSING);
        assertThat(fixtures.as(() -> payments.list(AGENT, ready.id()))).isEmpty();
    }

    @Test
    void le_telephone_du_payeur_est_normalise_ou_refuse() {
        BillingFixtures fixtures = BillingFixtures.withMerchant(quotes, box);
        Quote ready = fixtures.ready();

        BusinessException blank = refusal(fixtures, () -> payments.request(AGENT, ready.id(), PaymentInput.mobile(" ")));
        assertThat(blank.violations()).extracting(FieldViolation::pointer, FieldViolation::code)
                .containsExactly(tuple("/payerPhone", "REQUIRED"));
        BusinessException invalid = refusal(fixtures, () -> payments.request(AGENT, ready.id(), PaymentInput.mobile("12")));
        assertThat(invalid.violations()).extracting(FieldViolation::pointer, FieldViolation::code)
                .containsExactly(tuple("/payerPhone", "INVALID_FORMAT"));
        BusinessException method = refusal(fixtures, () -> payments.request(AGENT, ready.id(), new PaymentInput("CARTE", fixtures.phone, null, null, null)));
        assertThat(method.violations()).extracting(FieldViolation::pointer).containsExactly("/method");

        PaymentRequest request = fixtures.as(() -> payments.request(AGENT, ready.id(), PaymentInput.mobile("622 12 34 56")));
        assertThat(request.payerPhone()).isEqualTo("+224622123456");
    }

    @Test
    void l_agent_annule_une_demande_en_attente() {
        BillingFixtures fixtures = BillingFixtures.withMerchant(quotes, box);
        Quote ready = fixtures.ready();
        PaymentRequest request = fixtures.as(() -> payments.request(AGENT, ready.id(), PaymentInput.mobile(fixtures.phone)));

        PaymentRequest cancelled = fixtures.as(() -> payments.cancel(AGENT, request.id(), ANY));

        assertThat(cancelled.status()).isEqualTo(PaymentStatus.CANCELLED);
        assertThat(cancelled.cancelledBy()).isEqualTo("agent");
        assertThat(cancelled.cancelledAt()).isNotNull();
        assertThat(cancelled.version()).isGreaterThan(request.version());
        assertThat(simulator.payment(request.reference()).orElseThrow().state()).isEqualTo("CANCELLED");
        assertThat(QuoteFixtures.auditActions(fixtures.tenant)).contains("payment.cancelled:" + request.reference());
        assertThat(refusal(fixtures, () -> payments.cancel(AGENT, request.id(), ANY)).code())
                .isEqualTo(ErrorCode.INVALID_STATE_TRANSITION);
    }

    @Test
    void la_passerelle_en_panne_rend_503_et_garde_l_echec() {
        BillingFixtures fixtures = BillingFixtures.withMerchant(quotes, box);
        Quote ready = fixtures.ready();
        simulator.simulateOutage(true);

        assertThat(refusal(fixtures, () -> payments.request(AGENT, ready.id(), PaymentInput.mobile(fixtures.phone))).code())
                .isEqualTo(ErrorCode.PAYMENT_UNAVAILABLE);

        PaymentRequest failed = fixtures.as(() -> payments.list(AGENT, ready.id())).getFirst();
        assertThat(failed.status()).isEqualTo(PaymentStatus.FAILED);
        assertThat(failed.failureReason()).contains("indisponible");
        assertThat(QuoteFixtures.auditActions(fixtures.tenant)).contains("payment.failed:" + failed.reference());
        simulator.simulateOutage(false);
        assertThat(fixtures.as(() -> payments.request(AGENT, ready.id(), PaymentInput.mobile(fixtures.phone))).status())
                .isEqualTo(PaymentStatus.PENDING);
    }
}
