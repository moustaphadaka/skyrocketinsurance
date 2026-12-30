package com.skyrocket.core.policy;

import static com.skyrocket.core.billing.BillingFixtures.AGENT;
import static com.skyrocket.core.billing.BillingFixtures.ANY;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

import com.skyrocket.core.attestation.Attestation;
import com.skyrocket.core.attestation.Attestations;
import com.skyrocket.core.audit.AuditEntry;
import com.skyrocket.core.billing.BillingFixtures;
import com.skyrocket.core.billing.CashDesk;
import com.skyrocket.core.billing.Invoice;
import com.skyrocket.core.billing.InvoiceStatus;
import com.skyrocket.core.billing.PaymentInput;
import com.skyrocket.core.billing.PaymentService;
import com.skyrocket.core.document.StoredDocument;
import com.skyrocket.core.messaging.internal.MemoryMessageBox;
import com.skyrocket.core.quote.Quote;
import com.skyrocket.core.quote.QuoteService;
import com.skyrocket.core.support.IntegrationTest;
import com.skyrocket.kernel.error.BusinessException;
import com.skyrocket.kernel.error.ErrorCode;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Supplier;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.event.ApplicationEvents;
import org.springframework.test.context.event.RecordApplicationEvents;
import tools.jackson.databind.node.JsonNodeFactory;

/**
 * Acceptation du renouvellement (§5.7) : le paiement de la première échéance du terme proposé renouvelle le contrat, une
 * fois — transaction {@code RENEWAL}, nouvel en-tête, conditions particulières et attestation de la nouvelle période ;
 * les actes suivants partent du début du nouveau terme.
 */
@RecordApplicationEvents
class PolicyRenewalAcceptanceTest extends IntegrationTest {

    @Autowired
    PolicyRenewals renewals;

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

    @Autowired
    ApplicationEvents events;

    private record Issued(BillingFixtures fixtures, Policy policy) {

        <T> T as(Supplier<T> work) {
            return fixtures.as(work);
        }

        UUID id() {
            return policy.id();
        }
    }

    private Issued issued(BillingFixtures fixtures) {
        Quote ready = fixtures.ready(LocalDate.now(ZoneOffset.UTC).plusDays(10));
        fixtures.as(() -> desk.current(AGENT).orElseGet(() -> desk.open(AGENT, BigDecimal.ZERO)));
        fixtures.as(() -> payments.request(AGENT, ready.id(),
                new PaymentInput("CASH", null, null, null, "Mamadou Diallo")));
        return new Issued(fixtures, fixtures.as(() -> policies.bind(AGENT, ready.id(), ANY)));
    }

    /** Contrat annuel payé par semestre (remise à 0), effet dans dix jours. */
    private Issued semiannual() {
        return issued(BillingFixtures.withInstalments(quotes, box, "SEMESTRIEL"));
    }

    private PolicyRenewal prepare(Issued issued, RenewalInput input) {
        return issued.as(() -> renewals.prepare(AGENT, issued.id(), ANY, input));
    }

    private List<Invoice> term(Issued issued, int term) {
        return issued.as(() -> policies.invoices(AGENT, issued.id())).stream()
                .filter(invoice -> Integer.valueOf(term).equals(invoice.term()))
                .toList();
    }

    private void pay(Issued issued, Invoice invoice) {
        issued.as(() -> payments.request(AGENT,
                new PaymentInput("CASH", null, null, null, "Mamadou Diallo").forInvoice(invoice.id())));
    }

    /** Propose le renouvellement et paie la première échéance du terme : rend la proposition. */
    private PolicyRenewal renewed(Issued issued, RenewalInput input) {
        PolicyRenewal proposal = prepare(issued, input);
        pay(issued, term(issued, 2).getFirst());
        return proposal;
    }

    private Policy reread(Issued issued) {
        return issued.as(() -> policies.find(AGENT, issued.id()));
    }

    private List<PolicyTransaction> transactions(Issued issued) {
        return issued.as(() -> ledger.transactions(issued.id()));
    }

    private String text(Issued issued, UUID documentId) {
        PolicyDocument read = issued.as(() -> policies.document(AGENT, issued.id(), documentId));
        try (PDDocument pdf = Loader.loadPDF(read.content())) {
            return new PDFTextStripper().getText(pdf).replace('\u00A0', ' ').replaceAll("\\s+", " ");
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static BusinessException refusal(Issued issued, Supplier<?> action) {
        Throwable thrown = catchThrowable(() -> issued.as(action));
        assertThat(thrown).isInstanceOf(BusinessException.class);
        return (BusinessException) thrown;
    }

    private long renewedEvents(Issued issued) {
        return events.stream(PolicyRenewed.class).filter(renewed -> renewed.policyId().equals(issued.id())).count();
    }

    @Test
    void payer_la_premiere_echeance_renouvelle_le_contrat() {
        Issued issued = semiannual();
        Policy before = issued.policy();
        PolicyRenewal proposal = prepare(issued, new RenewalInput(Map.of("remise", JsonNodeFactory.instance
                .numberNode(new BigDecimal("-10"))), null));
        List<Invoice> next = term(issued, 2);
        assertThat(reread(issued).endsOn()).isEqualTo(before.endsOn());

        pay(issued, next.getFirst());

        Policy after = reread(issued);
        assertThat(after.term()).isEqualTo(2);
        assertThat(after.termStartsOn()).isEqualTo(proposal.startsOn()).isEqualTo(before.endsOn().plusDays(1));
        assertThat(after.endsOn()).isEqualTo(proposal.endsOn());
        assertThat(after.startsAt()).isEqualTo(before.startsAt());
        assertThat(after.versionNumber()).isEqualTo(proposal.versionNumber());
        assertThat(after.inputs()).isEqualTo(proposal.inputs());
        assertThat(after.total()).isEqualByComparingTo(proposal.total());
        assertThat(after.version()).isGreaterThan(before.version());
        PolicyTransaction renewal = transactions(issued).getLast();
        assertThat(renewal.type()).isEqualTo(PolicyTransactionType.RENEWAL);
        assertThat(renewal.effectiveOn()).isEqualTo(proposal.startsOn());
        assertThat(renewal.endsOn()).isEqualTo(proposal.endsOn());
        assertThat(renewal.recordedBy()).isEqualTo("system:renewal");
        assertThat(renewal.documentId()).isNotNull();
        PolicyRenewal accepted = issued.as(() -> renewals.current(AGENT, issued.id())).orElseThrow();
        assertThat(accepted.state()).isEqualTo(RenewalState.ACCEPTED);
        assertThat(accepted.transactionId()).isEqualTo(renewal.id());
        assertThat(accepted.decidedBy()).isEqualTo("system:renewal");
        assertThat(issued.as(() -> renewals.current(AGENT, issued.id())))
                .map(PolicyRenewal::term).contains(2);
        assertThat(issued.as(() -> lifecycle.coverage(AGENT, issued.id(), proposal.startsOn(), null)).status())
                .isEqualTo(PolicyStatus.IN_FORCE);
        assertThat(issued.as(() -> lifecycle.coverage(AGENT, issued.id(), proposal.endsOn(), null)).status())
                .isEqualTo(PolicyStatus.IN_FORCE);
        assertThat(issued.as(() -> lifecycle.coverage(AGENT, issued.id(), before.endsOn(), null)).status())
                .isEqualTo(PolicyStatus.IN_FORCE);
        assertThat(term(issued, 2)).extracting(Invoice::status)
                .containsExactly(InvoiceStatus.PAID, InvoiceStatus.ISSUED);
        assertThat(renewedEvents(issued)).isEqualTo(1);
        PolicyRenewed event = events.stream(PolicyRenewed.class)
                .filter(renewed -> renewed.policyId().equals(issued.id())).findFirst().orElseThrow();
        assertThat(event.startsOn()).isEqualTo(proposal.startsOn());
        assertThat(event.endsOn()).isEqualTo(proposal.endsOn());
        assertThat(event.total()).isEqualByComparingTo(proposal.total());
        assertThat(issued.as(() -> policies.history(AGENT, issued.id()))).extracting(AuditEntry::action)
                .contains("policy.renewed");
    }

    @Test
    void le_renouvellement_delivre_l_attestation_de_la_nouvelle_periode() {
        Issued issued = issued(BillingFixtures.withQuestionnaire(quotes, box, "RC-1234-A", false));
        Attestation first = issued.as(() -> attestations.forPolicy(AGENT, issued.id())).orElseThrow();

        PolicyRenewal proposal = renewed(issued, new RenewalInput(Map.of(), null));

        Attestation renewed = issued.as(() -> attestations.forPolicy(AGENT, issued.id())).orElseThrow();
        assertThat(renewed.id()).isNotEqualTo(first.id());
        assertThat(renewed.startsAt()).isEqualTo(proposal.startsOn().atStartOfDay(ZoneOffset.UTC).toInstant());
        assertThat(renewed.endsOn()).isEqualTo(proposal.endsOn());
        assertThat(renewed.plate()).isEqualTo("RC-1234-A");
        assertThat(renewed.revokedAt()).isNull();
        Attestation kept = issued.as(() -> attestations.find(AGENT, first.id()));
        assertThat(kept.revokedAt()).isNull();
        assertThat(kept.endsOn()).isEqualTo(issued.policy().endsOn());
    }

    @Test
    void les_conditions_particulieres_de_renouvellement_sont_produites() {
        Issued issued = semiannual();

        PolicyRenewal proposal = renewed(issued, new RenewalInput(Map.of(), null));

        List<StoredDocument> schedules = issued.as(() -> policies.documents(AGENT, issued.id())).stream()
                .filter(document -> document.kind().equals("POLICY_SCHEDULE"))
                .toList();
        assertThat(schedules).hasSize(2);
        StoredDocument schedule = schedules.stream()
                .filter(document -> document.fileName().endsWith("-conditions-particulieres-terme-2.pdf"))
                .findFirst().orElseThrow();
        String text = text(issued, schedule.id());
        assertThat(text).contains("Renouvellement").contains("Terme n° 2")
                .contains(PolicyActs.DAY.format(proposal.startsOn()))
                .contains(PolicyActs.DAY.format(proposal.endsOn()))
                .contains(issued.policy().number());
        assertThat(text).doesNotContain("Déclarations du souscripteur");
    }

    @Test
    void payer_la_deuxieme_echeance_ne_renouvelle_pas_de_nouveau() {
        Issued issued = semiannual();
        renewed(issued, new RenewalInput(Map.of(), null));
        Policy once = reread(issued);

        pay(issued, term(issued, 2).get(1));

        Policy after = reread(issued);
        assertThat(after.term()).isEqualTo(2);
        assertThat(after.endsOn()).isEqualTo(once.endsOn());
        assertThat(transactions(issued)).filteredOn(transaction -> transaction.type()
                == PolicyTransactionType.RENEWAL).hasSize(1);
        assertThat(renewedEvents(issued)).isEqualTo(1);
        assertThat(term(issued, 2)).extracting(Invoice::status)
                .containsExactly(InvoiceStatus.PAID, InvoiceStatus.PAID);
    }

    @Test
    void resilier_dans_la_nouvelle_periode_calcule_la_ristourne_sur_le_nouveau_prix() {
        Issued issued = semiannual();
        PolicyRenewal proposal = renewed(issued, new RenewalInput(Map.of("remise", JsonNodeFactory.instance
                .numberNode(new BigDecimal("-10"))), null));
        Policy after = reread(issued);
        assertThat(after.price().netPremium()).isNotEqualByComparingTo(issued.policy().price().netPremium());
        LocalDate effectiveOn = proposal.startsOn().plusDays(30);

        CancellationSimulation simulation = issued.as(() -> lifecycle.simulateCancellation(AGENT, issued.id(),
                effectiveOn, CancellationReason.VEHICLE_SOLD));

        Refund expected = Refund.cancellation(proposal.price().netPremium(), proposal.currency(),
                proposal.startsOn(), proposal.endsOn(), effectiveOn, CancellationReason.VEHICLE_SOLD);
        assertThat(simulation.refund().amount()).isEqualByComparingTo(expected.amount());
        assertThat(simulation.refund().termDays()).isEqualTo(expected.termDays());
        assertThat(simulation.refund().unexpiredDays()).isEqualTo(expected.unexpiredDays());
    }

    @Test
    void un_acte_date_dans_l_ancienne_periode_est_refuse_apres_le_renouvellement() {
        Issued issued = semiannual();
        renewed(issued, new RenewalInput(Map.of(), null));
        LocalDate inOldTerm = issued.policy().termStartsOn().plusDays(30);

        BusinessException refused = refusal(issued, () -> lifecycle.cancel(AGENT, issued.id(), ANY, inOldTerm,
                CancellationReason.VEHICLE_SOLD, null));

        assertThat(refused.code()).isEqualTo(ErrorCode.VALIDATION_FAILED);
        assertThat(refusal(issued, () -> lifecycle.simulateCancellation(AGENT, issued.id(), inOldTerm,
                CancellationReason.VEHICLE_SOLD)).code()).isEqualTo(ErrorCode.VALIDATION_FAILED);
    }

    @Test
    void ne_pas_renouveler_apres_le_paiement_est_refuse() {
        Issued issued = semiannual();
        renewed(issued, new RenewalInput(Map.of(), null));
        Policy after = reread(issued);

        BusinessException refused = refusal(issued, () -> renewals.decline(AGENT, issued.id(), ANY,
                new NonRenewalInput(NonRenewalReason.INSURED_REQUEST, null)));

        assertThat(refused.code()).isEqualTo(ErrorCode.INVALID_STATE_TRANSITION);
        assertThat(refused.getMessage()).contains("renouvelé");
        assertThat(refusal(issued, () -> renewals.prepare(AGENT, issued.id(), ANY,
                new RenewalInput(Map.of(), null))).code()).isEqualTo(ErrorCode.INVALID_STATE_TRANSITION);
        assertThat(issued.as(() -> lifecycle.allowedActions(AGENT, after)))
                .doesNotContain("preparePolicyRenewal", "declinePolicyRenewal");
    }
}
