package com.skyrocket.core.policy;

import static com.skyrocket.core.billing.BillingFixtures.AGENT;
import static com.skyrocket.core.billing.BillingFixtures.ANY;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.groups.Tuple.tuple;

import com.skyrocket.core.attestation.Attestation;
import com.skyrocket.core.attestation.Attestations;
import com.skyrocket.core.audit.AuditEntry;
import com.skyrocket.core.billing.BillingFixtures;
import com.skyrocket.core.billing.CashDesk;
import com.skyrocket.core.billing.Invoice;
import com.skyrocket.core.billing.InvoiceStatus;
import com.skyrocket.core.billing.PaymentInput;
import com.skyrocket.core.billing.PaymentService;
import com.skyrocket.core.common.tenancy.TenantContext;
import com.skyrocket.core.document.StoredDocument;
import com.skyrocket.core.messaging.MessageFormats;
import com.skyrocket.core.messaging.internal.MemoryMessageBox;
import com.skyrocket.core.policy.PolicyTimeline.Segment;
import com.skyrocket.core.quote.Quote;
import com.skyrocket.core.quote.QuoteService;
import com.skyrocket.core.support.IntegrationTest;
import com.skyrocket.core.support.OwnerDatabase;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import java.util.function.Supplier;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * Procédure de non-paiement du pack (§5.8, art. 13 du Code CIMA ; pack de test 10/30/10) : mise en demeure dix jours
 * après l'échéance impayée, suspension trente jours après, résiliation dix jours après la suspension ; le paiement
 * arrête la procédure et remet en vigueur au lendemain un contrat qu'elle a suspendu.
 */
class PolicyDunningTest extends IntegrationTest {

    @Autowired
    QuoteService quotes;

    @Autowired
    PaymentService payments;

    @Autowired
    CashDesk desk;

    @Autowired
    PolicyService policies;

    @Autowired
    PolicyLifecycle lifecycle;

    @Autowired
    PolicyLedger ledger;

    @Autowired
    PolicyReceivables receivables;

    @Autowired
    DunningRepository dunnings;

    @Autowired
    Attestations attestations;

    @Autowired
    MemoryMessageBox box;

    @Autowired
    JdbcClient jdbc;

    private record Issued(BillingFixtures fixtures, Policy policy) {

        <T> T as(Supplier<T> work) {
            return fixtures.as(work);
        }

        UUID id() {
            return policy.id();
        }
    }

    /** Contrat trimestriel émis, la première échéance payée en espèces, prenant effet dans dix jours. */
    private Issued issued() {
        BillingFixtures fixtures = BillingFixtures.withInstalments(quotes, box, "TRIMESTRIEL");
        Quote ready = fixtures.ready(LocalDate.now(ZoneOffset.UTC).plusDays(10));
        fixtures.as(() -> desk.current(AGENT).orElseGet(() -> desk.open(AGENT, BigDecimal.ZERO)));
        fixtures.as(() -> payments.request(AGENT, ready.id(),
                new PaymentInput("CASH", null, null, null, "Mamadou Diallo")));
        return new Issued(fixtures, fixtures.as(() -> policies.bind(AGENT, ready.id(), ANY)));
    }

    private List<Invoice> invoicesOf(Issued issued) {
        return issued.as(() -> policies.invoices(AGENT, issued.id()));
    }

    private Invoice instalment(Issued issued, int rank) {
        return invoicesOf(issued).get(rank - 1);
    }

    private DunningStep dun(Issued issued, Invoice invoice, LocalDate today) {
        return issued.as(() -> receivables.dun(invoice.id(), today));
    }

    private void pay(Issued issued, Invoice invoice) {
        issued.as(() -> payments.request(AGENT,
                new PaymentInput("CASH", null, null, null, "Mamadou Diallo").forInvoice(invoice.id())));
    }

    private Dunning dunning(Issued issued, Invoice invoice) {
        return issued.as(() -> dunnings.find(invoice.id())).orElseThrow();
    }

    private List<PolicyTransaction> transactions(Issued issued) {
        return issued.as(() -> ledger.transactions(issued.id()));
    }

    private List<String> documents(Issued issued) {
        return issued.as(() -> policies.documents(AGENT, issued.id())).stream().map(StoredDocument::kind).toList();
    }

    private List<String> history(Issued issued) {
        return issued.as(() -> policies.history(AGENT, issued.id())).stream().map(AuditEntry::action).toList();
    }

    private PolicyStatus statusOn(Issued issued, LocalDate on) {
        return issued.as(() -> lifecycle.coverage(AGENT, issued.id(), on, null)).status();
    }

    private Attestation attestation(Issued issued) {
        return issued.as(() -> attestations.forPolicy(AGENT, issued.id())).orElseThrow();
    }

    private List<String> sent(Issued issued, String template) {
        return TenantContext.callAs(issued.fixtures().tenant, () -> jdbc.sql(
                        "select text from messaging.message where template = :template order by created_at")
                .param("template", template)
                .query(String.class)
                .list());
    }

    private static Instant midnight(LocalDate day) {
        return day.atStartOfDay(ZoneOffset.UTC).toInstant();
    }

    @Test
    void mise_en_demeure_a_j_plus_dix() {
        Issued issued = issued();
        Invoice second = instalment(issued, 2);
        LocalDate notice = second.dueDate().plusDays(10);

        assertThat(dun(issued, second, notice.minusDays(1))).isEqualTo(DunningStep.NONE);
        assertThat(dun(issued, second, notice)).isEqualTo(DunningStep.FORMAL_NOTICE);

        Dunning dunning = dunning(issued, second);
        assertThat(dunning.policyId()).isEqualTo(issued.id());
        assertThat(dunning.noticeOn()).isEqualTo(notice);
        assertThat(dunning.noticeDocumentId()).isNotNull();
        assertThat(dunning.open()).isTrue();
        assertThat(documents(issued)).containsOnlyOnce(PolicyDocuments.FORMAL_NOTICE);
        assertThat(sent(issued, "FORMAL_NOTICE")).singleElement().satisfies(text -> assertThat(text)
                .contains(issued.policy().number()).contains(second.number())
                .contains(MessageFormats.date(notice.plusDays(30), "fr")));
        assertThat(history(issued)).contains("policy.formal_notice");
        assertThat(transactions(issued)).hasSize(1);
        assertThat(statusOn(issued, notice)).isEqualTo(PolicyStatus.IN_FORCE);
    }

    @Test
    void suspension_trente_jours_apres() {
        Issued issued = issued();
        Invoice second = instalment(issued, 2);
        LocalDate notice = second.dueDate().plusDays(10);
        LocalDate suspension = notice.plusDays(30);
        Attestation first = attestation(issued);
        dun(issued, second, notice);

        assertThat(dun(issued, second, suspension.minusDays(1))).isEqualTo(DunningStep.NONE);
        assertThat(dun(issued, second, suspension)).isEqualTo(DunningStep.SUSPENSION);

        assertThat(transactions(issued)).extracting(PolicyTransaction::type, PolicyTransaction::effectiveOn,
                PolicyTransaction::reason, PolicyTransaction::recordedBy).containsExactly(
                        tuple(PolicyTransactionType.NEW_BUSINESS, issued.policy().termStartsOn(), null,
                                issued.policy().issuedBy()),
                        tuple(PolicyTransactionType.SUSPENSION, suspension, "UNPAID_PREMIUM", "system:dunning"));
        assertThat(transactions(issued).getLast().note()).contains(second.number());
        assertThat(statusOn(issued, suspension)).isEqualTo(PolicyStatus.SUSPENDED);
        assertThat(statusOn(issued, suspension.minusDays(1))).isEqualTo(PolicyStatus.IN_FORCE);
        assertThat(issued.as(() -> attestations.find(AGENT, first.id())).revokedAt()).isEqualTo(midnight(suspension));
        Dunning dunning = dunning(issued, second);
        assertThat(dunning.suspendedOn()).isEqualTo(suspension);
        assertThat(dunning.suspensionTransactionId()).isEqualTo(transactions(issued).getLast().id());
        assertThat(sent(issued, "POLICY_SUSPENDED_UNPAID")).singleElement().satisfies(text -> assertThat(text)
                .contains(issued.policy().number()).contains(MessageFormats.date(suspension, "fr")));
        assertThat(history(issued)).contains("policy.suspended");
    }

    @Test
    void resiliation_dix_jours_apres_la_suspension() {
        Issued issued = issued();
        Invoice second = instalment(issued, 2);
        LocalDate notice = second.dueDate().plusDays(10);
        LocalDate suspension = notice.plusDays(30);
        LocalDate cancellation = suspension.plusDays(10);
        dun(issued, second, notice);
        dun(issued, second, suspension);

        assertThat(dun(issued, second, cancellation.minusDays(1))).isEqualTo(DunningStep.NONE);
        assertThat(dun(issued, second, cancellation)).isEqualTo(DunningStep.CANCELLATION);

        PolicyTransaction cancelled = transactions(issued).getLast();
        assertThat(cancelled.type()).isEqualTo(PolicyTransactionType.CANCELLATION);
        assertThat(cancelled.effectiveOn()).isEqualTo(cancellation);
        assertThat(cancelled.reason()).isEqualTo("NON_PAYMENT");
        assertThat(cancelled.refund()).isEqualByComparingTo("0");
        assertThat(invoicesOf(issued)).extracting(Invoice::instalment, Invoice::status).containsExactly(
                tuple(1, InvoiceStatus.PAID), tuple(2, InvoiceStatus.ISSUED), tuple(3, InvoiceStatus.CANCELLED),
                tuple(4, InvoiceStatus.CANCELLED));
        assertThat(statusOn(issued, cancellation)).isEqualTo(PolicyStatus.CANCELLED);
        Dunning dunning = dunning(issued, second);
        assertThat(dunning.cancelledOn()).isEqualTo(cancellation);
        assertThat(dunning.cancellationTransactionId()).isEqualTo(cancelled.id());
        assertThat(dunning.outcome()).isEqualTo(Dunning.POLICY_ENDED);
        assertThat(dunning.open()).isFalse();
        assertThat(dun(issued, second, cancellation.plusDays(10))).isEqualTo(DunningStep.NONE);
        assertThat(history(issued)).contains("policy.cancelled");
    }

    @Test
    void payer_apres_la_mise_en_demeure_arrete_la_procedure() {
        Issued issued = issued();
        Invoice second = instalment(issued, 2);
        LocalDate notice = second.dueDate().plusDays(10);
        dun(issued, second, notice);

        pay(issued, second);

        Dunning dunning = dunning(issued, second);
        assertThat(dunning.outcome()).isEqualTo(Dunning.PAID);
        assertThat(dunning.closedOn()).isEqualTo(notice);
        assertThat(dun(issued, second, notice.plusDays(30))).isEqualTo(DunningStep.NONE);
        assertThat(transactions(issued)).extracting(PolicyTransaction::type)
                .containsExactly(PolicyTransactionType.NEW_BUSINESS);
    }

    @Test
    void payer_apres_la_suspension_remet_en_vigueur_le_lendemain() {
        Issued issued = issued();
        Invoice second = instalment(issued, 2);
        LocalDate notice = second.dueDate().plusDays(10);
        LocalDate suspension = notice.plusDays(30);
        dun(issued, second, notice);
        dun(issued, second, suspension);
        Attestation suspended = attestation(issued);

        pay(issued, second);

        LocalDate reinstatement = suspension.plusDays(1);
        assertThat(transactions(issued)).extracting(PolicyTransaction::type, PolicyTransaction::effectiveOn,
                PolicyTransaction::endsOn).containsExactly(
                        tuple(PolicyTransactionType.NEW_BUSINESS, issued.policy().termStartsOn(),
                                issued.policy().endsOn()),
                        tuple(PolicyTransactionType.SUSPENSION, suspension, issued.policy().endsOn()),
                        tuple(PolicyTransactionType.REINSTATEMENT, reinstatement, issued.policy().endsOn()));
        assertThat(issued.as(() -> ledger.currentSegments(issued.id()))).containsExactly(
                new Segment(PolicyStatus.IN_FORCE, issued.policy().termStartsOn(), suspension),
                new Segment(PolicyStatus.SUSPENDED, suspension, reinstatement),
                new Segment(PolicyStatus.IN_FORCE, reinstatement, issued.policy().endsOn().plusDays(1)));
        Attestation renewed = attestation(issued);
        assertThat(renewed.id()).isNotEqualTo(suspended.id());
        assertThat(renewed.startsAt()).isEqualTo(midnight(reinstatement));
        assertThat(renewed.endsOn()).isEqualTo(issued.policy().endsOn());
        assertThat(dunning(issued, second).outcome()).isEqualTo(Dunning.PAID);
        issued.as(() -> {
            receivables.onPaid(second.id(), reinstatement);
            return null;
        });
        assertThat(transactions(issued)).hasSize(3);
        assertThat(dun(issued, second, suspension.plusDays(10))).isEqualTo(DunningStep.NONE);
        assertThat(history(issued)).contains("policy.reinstated");
    }

    @Test
    void une_seule_procedure_par_contrat() {
        Issued issued = issued();
        Invoice second = instalment(issued, 2);
        Invoice third = instalment(issued, 3);
        LocalDate late = third.dueDate().plusDays(10);

        assertThat(dun(issued, third, late)).isEqualTo(DunningStep.NONE);
        assertThat(dun(issued, second, late)).isEqualTo(DunningStep.FORMAL_NOTICE);
        assertThat(dun(issued, third, late)).isEqualTo(DunningStep.NONE);

        assertThat(issued.as(() -> dunnings.openFor(issued.id()))).get()
                .satisfies(open -> assertThat(open.invoiceId()).isEqualTo(second.id()));
        assertThat(issued.as(() -> dunnings.find(third.id()))).isEmpty();
        assertThat(documents(issued)).containsOnlyOnce(PolicyDocuments.FORMAL_NOTICE);
    }

    @Test
    void un_contrat_resilie_par_l_agent_clot_la_procedure() {
        Issued issued = issued();
        Invoice second = instalment(issued, 2);
        LocalDate notice = second.dueDate().plusDays(10);
        dun(issued, second, notice);
        issued.as(() -> lifecycle.cancel(AGENT, issued.id(), ANY, notice.plusDays(5), CancellationReason.VEHICLE_SOLD,
                null));

        assertThat(dun(issued, second, notice.plusDays(30))).isEqualTo(DunningStep.NONE);

        Dunning dunning = dunning(issued, second);
        assertThat(dunning.outcome()).isEqualTo(Dunning.POLICY_ENDED);
        assertThat(dunning.suspendedOn()).isNull();
        assertThat(transactions(issued)).extracting(PolicyTransaction::type).containsExactly(
                PolicyTransactionType.NEW_BUSINESS, PolicyTransactionType.CANCELLATION);
    }

    @Test
    void un_pack_sans_procedure_ne_met_pas_en_demeure() {
        Issued issued = issued();
        Invoice second = instalment(issued, 2);
        OwnerDatabase.execute("update policy.policy set price = jsonb_set(price, '{pack,version}', '\"2999.1\"')"
                + " where id = '" + issued.id() + "'");

        assertThat(dun(issued, second, second.dueDate().plusDays(10))).isEqualTo(DunningStep.NONE);
        assertThat(dun(issued, second, second.dueDate().plusDays(60))).isEqualTo(DunningStep.NONE);

        assertThat(issued.as(() -> dunnings.find(second.id()))).isEmpty();
        assertThat(documents(issued)).doesNotContain(PolicyDocuments.FORMAL_NOTICE);
    }

    @Test
    void une_seconde_passe_le_meme_jour_ne_fait_rien() {
        Issued issued = issued();
        Invoice second = instalment(issued, 2);
        LocalDate notice = second.dueDate().plusDays(10);
        dun(issued, second, notice);

        assertThat(dun(issued, second, notice)).isEqualTo(DunningStep.NONE);

        assertThat(documents(issued)).containsOnlyOnce(PolicyDocuments.FORMAL_NOTICE);
        assertThat(sent(issued, "FORMAL_NOTICE")).hasSize(1);
    }
}
