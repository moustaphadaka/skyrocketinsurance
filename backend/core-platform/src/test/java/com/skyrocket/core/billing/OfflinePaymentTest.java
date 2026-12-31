package com.skyrocket.core.billing;

import static com.skyrocket.core.billing.BillingFixtures.ADMIN;
import static com.skyrocket.core.billing.BillingFixtures.ADMIN2;
import static com.skyrocket.core.billing.BillingFixtures.AGENT;
import static com.skyrocket.core.billing.BillingFixtures.ANY;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

import com.skyrocket.core.billing.internal.SimulatorGateway;
import com.skyrocket.core.messaging.internal.MemoryMessageBox;
import com.skyrocket.core.quote.Quote;
import com.skyrocket.core.quote.QuoteFixtures;
import com.skyrocket.core.quote.QuoteService;
import com.skyrocket.core.support.IntegrationTest;
import com.skyrocket.core.support.OwnerDatabase;
import com.skyrocket.kernel.error.BusinessException;
import com.skyrocket.kernel.error.ErrorCode;
import com.skyrocket.kernel.error.FieldViolation;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import java.util.function.Supplier;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** Espèces en caisse, virement et chèque (§5.4) : reçu immédiat, ou déclaration confirmée par un second valideur. */
class OfflinePaymentTest extends IntegrationTest {

    static final MerchantAccount BANK = new MerchantAccount("BANK", "DISTRIBUTOR", "SkyRocket Insurance",
            "GN-ECOBANK-0001-000123456789");

    @Autowired
    PaymentService payments;

    @Autowired
    CashDesk desk;

    @Autowired
    QuoteService quotes;

    @Autowired
    MemoryMessageBox box;

    @Autowired
    PaymentRequestRepository repository;

    @Autowired
    SimulatorGateway simulator;

    @AfterEach
    void restore() {
        simulator.simulateOutage(false);
    }

    private static BusinessException refusal(BillingFixtures fixtures, Supplier<?> action) {
        Throwable thrown = catchThrowable(() -> fixtures.as(action));
        assertThat(thrown).isInstanceOf(BusinessException.class);
        return (BusinessException) thrown;
    }

    private static PaymentInput cheque(String number) {
        return new PaymentInput("CHEQUE", null, number, "Ecobank Guinée", "Mamadou Diallo");
    }

    private static BigDecimal due(Quote quote) {
        var schedule = quote.price().schedule();
        return schedule.isEmpty() ? quote.total() : schedule.getFirst().amount();
    }

    @Test
    void l_agent_encaisse_en_especes_avec_un_recu() {
        BillingFixtures fixtures = BillingFixtures.withBank(quotes, box);
        Quote ready = fixtures.ready();
        CashSession session = fixtures.as(() -> desk.open(AGENT, new BigDecimal("50000")));

        PaymentRequest cash = fixtures.as(() -> payments.request(AGENT, ready.id(),
                new PaymentInput("CASH", null, null, null, "Mamadou Diallo")));

        assertThat(cash.method()).isEqualTo("CASH");
        assertThat(cash.status()).isEqualTo(PaymentStatus.CONFIRMED);
        assertThat(cash.amount()).isEqualByComparingTo(due(ready));
        assertThat(cash.details().receiptNumber()).matches("REC-\\d{4}-000001");
        assertThat(cash.transactionId()).isEqualTo(cash.details().receiptNumber());
        assertThat(cash.details().cashSessionId()).isEqualTo(session.id());
        assertThat(cash.details().confirmedBy()).isEqualTo("agent");
        assertThat(cash.details().payerName()).isEqualTo("Mamadou Diallo");
        assertThat(cash.confirmedAt()).isNotNull();
        assertThat(cash.expiresAt()).isNull();
        assertThat(cash.payerPhone()).isNull();
        assertThat(cash.merchant()).isEqualTo(BANK);
        assertThat(payments.allowedActions(AGENT, cash)).isEmpty();
        CashSession after = fixtures.as(() -> desk.find(AGENT, session.id()));
        assertThat(after.cashTotal()).isEqualByComparingTo(due(ready));
        assertThat(after.receiptCount()).isEqualTo(1);
        assertThat(repository.lookup(cash.reference())).isEmpty();
        assertThat(QuoteFixtures.auditActions(fixtures.tenant)).contains(
                "payment.requested:" + cash.reference(), "payment.confirmed:" + cash.reference());
        assertThat(refusal(fixtures, () -> payments.request(AGENT, ready.id(), PaymentInput.mobile(fixtures.phone)))
                .code()).isEqualTo(ErrorCode.INVALID_STATE_TRANSITION);
        assertThat(QuoteFixtures.tasks(fixtures.tenant)).isEmpty();
    }

    @Test
    void sans_caisse_ouverte_409_et_au_dela_du_plafond_409() {
        BillingFixtures fixtures = BillingFixtures.withBank(quotes, box);
        Quote ready = fixtures.ready();
        PaymentInput cash = new PaymentInput("CASH", null, null, null, null);

        assertThat(refusal(fixtures, () -> payments.request(AGENT, ready.id(), cash)).code())
                .isEqualTo(ErrorCode.CASH_SESSION_REQUIRED);

        CashSession session = fixtures.as(() -> desk.open(AGENT, BigDecimal.ZERO));
        OwnerDatabase.execute("""
                insert into billing.payment_request (tenant_id, reference, subject_type, subject_id, subject_label,
                    method, provider, amount, currency, instalment, instalments, merchant_holder_kind,
                    merchant_holder_name, merchant_account_code, status, created_at, created_by, confirmed_at,
                    transaction_id, receipt_number, cash_session_id, confirmed_by)
                values ('%s', 'PAI-%s', 'QUOTE', uuidv7(), 'D-TEST', 'CASH', 'cash-desk', 19999999, 'GNF', 1,
                    1, 'DISTRIBUTOR', 'SkyRocket Insurance', 'GN-ECOBANK', 'CONFIRMED', now(), 'agent', now(),
                    'REC-2000-000001', 'REC-2000-000001', '%s', 'agent')
                """.formatted(fixtures.tenant,
                        UUID.randomUUID().toString().replace("-", "").substring(0, 10).toUpperCase(),
                        session.id()));

        assertThat(refusal(fixtures, () -> payments.request(AGENT, ready.id(), cash)).code())
                .isEqualTo(ErrorCode.CASH_CEILING_EXCEEDED);
        assertThat(fixtures.as(() -> payments.list(AGENT, ready.id()))).isEmpty();
    }

    @Test
    void un_cheque_attend_un_second_valideur_qui_le_confirme() {
        BillingFixtures fixtures = BillingFixtures.withBank(quotes, box);
        Quote ready = fixtures.ready();

        BusinessException missing = refusal(fixtures, () -> payments.request(AGENT, ready.id(),
                new PaymentInput("CHEQUE", null, " ", null, null)));
        assertThat(missing.violations()).extracting(FieldViolation::pointer)
                .containsExactly("/externalReference", "/bankName");

        PaymentRequest declared = fixtures.as(() -> payments.request(AGENT, ready.id(), cheque("0012345")));

        assertThat(declared.status()).isEqualTo(PaymentStatus.PENDING);
        assertThat(declared.expiresAt()).isNull();
        assertThat(declared.merchant()).isEqualTo(BANK);
        assertThat(declared.details().externalReference()).isEqualTo("0012345");
        assertThat(declared.details().bankName()).isEqualTo("Ecobank Guinée");
        assertThat(declared.details().payerName()).isEqualTo("Mamadou Diallo");
        assertThat(payments.allowedActions(AGENT, declared)).containsExactly("cancel");
        assertThat(payments.allowedActions(ADMIN, declared)).containsExactly("cancel", "confirm", "reject");
        assertThat(QuoteFixtures.tasks(fixtures.tenant))
                .containsExactly("PAYMENT_VALIDATION OPEN - TENANT_ADMIN /souscription/devis/" + ready.id());

        PaymentRequest confirmed = fixtures.as(() -> payments.confirm(ADMIN, declared.id(), "REL-2026-12", ANY));

        assertThat(confirmed.status()).isEqualTo(PaymentStatus.CONFIRMED);
        assertThat(confirmed.transactionId()).isEqualTo("REL-2026-12");
        assertThat(confirmed.details().confirmedBy()).isEqualTo("adm");
        assertThat(confirmed.confirmedAt()).isNotNull();
        assertThat(QuoteFixtures.tasks(fixtures.tenant))
                .containsExactly("PAYMENT_VALIDATION COMPLETED CONFIRMED TENANT_ADMIN /souscription/devis/" + ready.id());
        assertThat(QuoteFixtures.auditActions(fixtures.tenant)).contains("payment.confirmed:" + declared.reference());
        assertThat(refusal(fixtures, () -> payments.confirm(ADMIN2, declared.id(), null, ANY)).code())
                .isEqualTo(ErrorCode.INVALID_STATE_TRANSITION);
    }

    @Test
    void le_declarant_ne_confirme_pas_son_virement() {
        BillingFixtures fixtures = BillingFixtures.withBank(quotes, box);
        Quote ready = fixtures.ready();

        PaymentRequest transfer = fixtures.as(() -> payments.request(ADMIN, ready.id(),
                new PaymentInput("BANK_TRANSFER", null, "VIR-778899", null, null)));

        assertThat(transfer.status()).isEqualTo(PaymentStatus.PENDING);
        assertThat(payments.allowedActions(ADMIN, transfer)).containsExactly("cancel", "confirmOnBehalf", "rejectOnBehalf");
        assertThat(refusal(fixtures, () -> payments.confirm(ADMIN, transfer.id(), null, ANY)).code())
                .isEqualTo(ErrorCode.ACCESS_DENIED);
        assertThat(refusal(fixtures, () -> payments.reject(ADMIN, transfer.id(), "Inconnu", ANY)).code())
                .isEqualTo(ErrorCode.ACCESS_DENIED);
        assertThat(refusal(fixtures, () -> payments.confirm(AGENT, transfer.id(), null, ANY)).code())
                .isEqualTo(ErrorCode.ACCESS_DENIED);

        PaymentRequest confirmed = fixtures.as(() -> payments.confirm(ADMIN2, transfer.id(), null, ANY));

        assertThat(confirmed.status()).isEqualTo(PaymentStatus.CONFIRMED);
        assertThat(confirmed.transactionId()).isEqualTo("VIR-778899");
        assertThat(confirmed.details().confirmedBy()).isEqualTo("adm2");
    }

    @Test
    void un_cheque_rejete_garde_le_motif_et_libere_le_devis() {
        BillingFixtures fixtures = BillingFixtures.withBank(quotes, box);
        Quote ready = fixtures.ready();
        PaymentRequest declared = fixtures.as(() -> payments.request(AGENT, ready.id(), cheque("0099999")));

        BusinessException blank = refusal(fixtures, () -> payments.reject(ADMIN, declared.id(), " ", ANY));
        assertThat(blank.violations()).extracting(FieldViolation::pointer).containsExactly("/reason");

        PaymentRequest rejected = fixtures.as(() -> payments.reject(ADMIN, declared.id(), "Chèque sans provision",
                ANY));

        assertThat(rejected.status()).isEqualTo(PaymentStatus.FAILED);
        assertThat(rejected.failureReason()).isEqualTo("Chèque sans provision");
        assertThat(QuoteFixtures.auditActions(fixtures.tenant)).contains("payment.failed:" + declared.reference());

        PaymentRequest transfer = fixtures.as(() -> payments.request(AGENT, ready.id(),
                new PaymentInput("BANK_TRANSFER", null, "VIR-1", null, null)));
        PaymentRequest cancelled = fixtures.as(() -> payments.cancel(AGENT, transfer.id(), ANY));

        assertThat(cancelled.status()).isEqualTo(PaymentStatus.CANCELLED);
        assertThat(QuoteFixtures.tasks(fixtures.tenant)).containsExactly(
                "PAYMENT_VALIDATION COMPLETED REJECTED TENANT_ADMIN /souscription/devis/" + ready.id(),
                "PAYMENT_VALIDATION COMPLETED WITHDRAWN TENANT_ADMIN /souscription/devis/" + ready.id());
        assertThat(fixtures.as(() -> payments.request(AGENT, ready.id(), PaymentInput.mobile(fixtures.phone)))
                .status()).isEqualTo(PaymentStatus.PENDING);
    }

    @Test
    void une_demande_hors_ligne_n_expire_pas_et_n_est_pas_interrogee() {
        BillingFixtures fixtures = BillingFixtures.withBank(quotes, box);
        Quote ready = fixtures.ready();
        PaymentRequest declared = fixtures.as(() -> payments.request(AGENT, ready.id(), cheque("0011111")));
        simulator.simulateOutage(true);

        assertThat(declared.effectiveStatus(Instant.now().plus(Duration.ofDays(30)))).isEqualTo(PaymentStatus.PENDING);
        assertThat(repository.lookup(declared.reference())).isEmpty();
        assertThat(fixtures.as(() -> payments.check(AGENT, declared.id())).status()).isEqualTo(PaymentStatus.PENDING);
        assertThat(fixtures.as(() -> payments.proposal(AGENT, ready.id()))).isEmpty();
    }
}
