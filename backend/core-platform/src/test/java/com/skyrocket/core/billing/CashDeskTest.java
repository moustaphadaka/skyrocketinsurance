package com.skyrocket.core.billing;

import static com.skyrocket.core.billing.BillingFixtures.ADMIN;
import static com.skyrocket.core.billing.BillingFixtures.AGENT;
import static com.skyrocket.core.billing.BillingFixtures.ANY;
import static com.skyrocket.core.common.tenancy.TenantContext.callAs;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

import com.skyrocket.core.common.security.Actor;
import com.skyrocket.core.quote.QuoteFixtures;
import com.skyrocket.core.support.IntegrationTest;
import com.skyrocket.kernel.error.BusinessException;
import com.skyrocket.kernel.error.ErrorCode;
import com.skyrocket.kernel.error.FieldViolation;
import java.math.BigDecimal;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.support.TransactionTemplate;

/** Caisse agence (§5.4) : session par caissier, clôture avec écart justifié, approbation par un autre, reçus. */
class CashDeskTest extends IntegrationTest {

    static final Actor AGENT2 = new Actor("sub-agent2", "agent2", Set.of("UNDERWRITER"));
    static final Actor ADMIN2 = new Actor("sub-adm2", "adm2", Set.of("TENANT_ADMIN"));

    @Autowired
    CashDesk desk;

    @Autowired
    CashSessionRepository sessions;

    @Autowired
    TransactionTemplate transactions;

    private static BusinessException refusal(UUID tenant, Supplier<?> action) {
        Throwable thrown = catchThrowable(() -> callAs(tenant, action));
        assertThat(thrown).isInstanceOf(BusinessException.class);
        return (BusinessException) thrown;
    }

    @Test
    void l_agent_ouvre_sa_caisse_une_seule_fois() {
        UUID tenant = QuoteFixtures.tenant();

        CashSession opened = callAs(tenant, () -> desk.open(AGENT, new BigDecimal("50000")));

        assertThat(opened.status()).isEqualTo(CashSessionStatus.OPEN);
        assertThat(opened.cashier()).isEqualTo("agent");
        assertThat(opened.currency()).isEqualTo("GNF");
        assertThat(opened.openingFloat()).isEqualByComparingTo("50000");
        assertThat(opened.cashTotal()).isEqualByComparingTo("0");
        assertThat(opened.receiptCount()).isZero();
        assertThat(callAs(tenant, () -> desk.current(AGENT))).map(CashSession::id).contains(opened.id());
        assertThat(callAs(tenant, () -> desk.current(AGENT2))).isEmpty();
        assertThat(refusal(tenant, () -> desk.open(AGENT, BigDecimal.ZERO)).code())
                .isEqualTo(ErrorCode.INVALID_STATE_TRANSITION);
        BusinessException negative = refusal(tenant, () -> desk.open(AGENT2, new BigDecimal("-1")));
        assertThat(negative.violations()).extracting(FieldViolation::pointer).containsExactly("/openingFloat");
        assertThat(refusal(tenant, () -> desk.open(BillingFixtures.BROKER, BigDecimal.ZERO)).code())
                .isEqualTo(ErrorCode.ACCESS_DENIED);
        assertThat(QuoteFixtures.auditActions(tenant)).contains("cash.opened:" + opened.label());
    }

    @Test
    void la_cloture_calcule_l_ecart_et_exige_une_justification() {
        UUID tenant = QuoteFixtures.tenant();
        CashSession opened = callAs(tenant, () -> desk.open(AGENT, new BigDecimal("50000")));

        BusinessException unjustified = refusal(tenant,
                () -> desk.close(AGENT, opened.id(), new BigDecimal("49000"), " ", null, ANY));
        assertThat(unjustified.code()).isEqualTo(ErrorCode.VALIDATION_FAILED);
        assertThat(unjustified.violations()).extracting(FieldViolation::pointer).containsExactly("/justification");
        assertThat(refusal(tenant, () -> desk.close(AGENT2, opened.id(), new BigDecimal("50000"), null, null, ANY))
                .code()).isEqualTo(ErrorCode.RESOURCE_NOT_FOUND);

        CashSession closed = callAs(tenant, () -> desk.close(AGENT, opened.id(), new BigDecimal("49000"),
                "Billet de 1 000 rendu en trop.", "BRD-0001", ANY));

        assertThat(closed.status()).isEqualTo(CashSessionStatus.CLOSED);
        assertThat(closed.expectedAmount()).isEqualByComparingTo("50000");
        assertThat(closed.countedAmount()).isEqualByComparingTo("49000");
        assertThat(closed.discrepancy()).isEqualByComparingTo("-1000");
        assertThat(closed.justification()).isEqualTo("Billet de 1 000 rendu en trop.");
        assertThat(closed.depositReference()).isEqualTo("BRD-0001");
        assertThat(closed.closedAt()).isNotNull();
        assertThat(callAs(tenant, () -> desk.current(AGENT))).isEmpty();
        assertThat(refusal(tenant, () -> desk.close(AGENT, opened.id(), new BigDecimal("49000"), "x", null, ANY))
                .code()).isEqualTo(ErrorCode.INVALID_STATE_TRANSITION);
        assertThat(QuoteFixtures.tasks(tenant))
                .containsExactly("CASH_CLOSING OPEN - TENANT_ADMIN /souscription/caisse/" + opened.id());

        CashSession exact = callAs(tenant, () -> desk.open(AGENT, new BigDecimal("10000")));
        CashSession balanced = callAs(tenant, () -> desk.close(AGENT, exact.id(), new BigDecimal("10000"), null,
                null, ANY));
        assertThat(balanced.discrepancy()).isEqualByComparingTo("0");
        assertThat(balanced.justification()).isNull();
        assertThat(QuoteFixtures.auditActions(tenant)).contains("cash.closed:" + opened.label());
    }

    @Test
    void l_administrateur_approuve_une_cloture_mais_pas_la_sienne() {
        UUID tenant = QuoteFixtures.tenant();
        CashSession agents = callAs(tenant, () -> desk.open(AGENT, new BigDecimal("20000")));
        callAs(tenant, () -> desk.close(AGENT, agents.id(), new BigDecimal("20000"), null, null, ANY));
        CashSession admins = callAs(tenant, () -> desk.open(ADMIN, new BigDecimal("5000")));
        CashSession adminsClosed = callAs(tenant, () -> desk.close(ADMIN, admins.id(), new BigDecimal("5000"), null,
                null, ANY));

        assertThat(callAs(tenant, () -> desk.allowedActions(ADMIN, adminsClosed))).containsExactly("approveOnBehalf");
        assertThat(refusal(tenant, () -> desk.approve(ADMIN, admins.id(), null, ANY)).code())
                .isEqualTo(ErrorCode.ACCESS_DENIED);
        assertThat(refusal(tenant, () -> desk.approve(AGENT2, agents.id(), null, ANY)).code())
                .isEqualTo(ErrorCode.ACCESS_DENIED);
        CashSession closed = callAs(tenant, () -> desk.find(ADMIN, agents.id()));
        assertThat(callAs(tenant, () -> desk.allowedActions(ADMIN, closed))).containsExactly("approve");

        CashSession approved = callAs(tenant, () -> desk.approve(ADMIN, agents.id(), "Conforme au bordereau.", ANY));
        CashSession approvedToo = callAs(tenant, () -> desk.approve(ADMIN2, admins.id(), null, ANY));

        assertThat(approved.status()).isEqualTo(CashSessionStatus.APPROVED);
        assertThat(approved.approvedBy()).isEqualTo("adm");
        assertThat(approved.approvalComment()).isEqualTo("Conforme au bordereau.");
        assertThat(approvedToo.approvedBy()).isEqualTo("adm2");
        assertThat(refusal(tenant, () -> desk.approve(ADMIN2, agents.id(), null, ANY)).code())
                .isEqualTo(ErrorCode.INVALID_STATE_TRANSITION);
        assertThat(QuoteFixtures.tasks(tenant)).containsExactly(
                "CASH_CLOSING COMPLETED APPROVED TENANT_ADMIN /souscription/caisse/" + agents.id(),
                "CASH_CLOSING COMPLETED APPROVED TENANT_ADMIN /souscription/caisse/" + admins.id());
        assertThat(QuoteFixtures.auditActions(tenant)).contains("cash.approved:" + agents.label());
    }

    @Test
    void le_caissier_ne_voit_que_ses_sessions() {
        UUID tenant = QuoteFixtures.tenant();
        CashSession mine = callAs(tenant, () -> desk.open(AGENT, BigDecimal.ZERO));
        CashSession theirs = callAs(tenant, () -> desk.open(AGENT2, BigDecimal.ZERO));
        callAs(tenant, () -> desk.close(AGENT2, theirs.id(), BigDecimal.ZERO, null, null, ANY));

        assertThat(callAs(tenant, () -> desk.list(AGENT, null, false, null, 50))).extracting(CashSession::id)
                .containsExactly(mine.id());
        assertThat(refusal(tenant, () -> desk.find(AGENT, theirs.id())).code())
                .isEqualTo(ErrorCode.RESOURCE_NOT_FOUND);
        assertThat(callAs(tenant, () -> desk.list(ADMIN, null, false, null, 50))).extracting(CashSession::id)
                .containsExactly(theirs.id(), mine.id());
        assertThat(callAs(tenant, () -> desk.list(ADMIN, CashSessionStatus.CLOSED, false, null, 50)))
                .extracting(CashSession::id).containsExactly(theirs.id());
        assertThat(callAs(tenant, () -> desk.list(ADMIN, null, true, null, 50))).isEmpty();
        assertThat(callAs(QuoteFixtures.tenant(), () -> desk.list(ADMIN, null, false, null, 50))).isEmpty();
    }

    @Test
    void les_recus_se_numerotent_par_annee_sans_doublon() throws Exception {
        UUID tenant = QuoteFixtures.tenant();

        List<String> first = IntStream.range(0, 3)
                .mapToObj(any -> callAs(tenant, () -> transactions.execute(status -> sessions.nextReceipt(2027))))
                .toList();
        String nextYear = callAs(tenant, () -> transactions.execute(status -> sessions.nextReceipt(2028)));

        assertThat(first).containsExactly("REC-2027-000001", "REC-2027-000002", "REC-2027-000003");
        assertThat(nextYear).isEqualTo("REC-2028-000001");

        List<CompletableFuture<String>> concurrent = IntStream.range(0, 12)
                .mapToObj(any -> CompletableFuture.supplyAsync(
                        () -> callAs(tenant, () -> transactions.execute(status -> sessions.nextReceipt(2029)))))
                .toList();
        CompletableFuture.allOf(concurrent.toArray(CompletableFuture[]::new)).get(30, TimeUnit.SECONDS);
        assertThat(concurrent.stream().map(CompletableFuture::join).distinct()).hasSize(12);
    }
}
