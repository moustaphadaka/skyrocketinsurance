package com.skyrocket.core.policy;

import static com.skyrocket.core.billing.BillingFixtures.ADMIN;
import static com.skyrocket.core.billing.BillingFixtures.AGENT;
import static com.skyrocket.core.billing.BillingFixtures.ANY;
import static org.assertj.core.api.Assertions.assertThat;

import com.skyrocket.core.billing.BillingFixtures;
import com.skyrocket.core.billing.CashDesk;
import com.skyrocket.core.billing.Invoice;
import com.skyrocket.core.billing.InvoiceKind;
import com.skyrocket.core.billing.InvoiceSettlement;
import com.skyrocket.core.billing.InvoiceSettlement.Lines;
import com.skyrocket.core.billing.InvoiceStatus;
import com.skyrocket.core.billing.Invoices;
import com.skyrocket.core.billing.PaymentInput;
import com.skyrocket.core.billing.PaymentRequest;
import com.skyrocket.core.billing.PaymentService;
import com.skyrocket.core.document.StoredDocument;
import com.skyrocket.core.messaging.internal.MemoryMessageBox;
import com.skyrocket.core.product.SalePrice.PackRef;
import com.skyrocket.core.quote.Quote;
import com.skyrocket.core.quote.QuoteService;
import com.skyrocket.core.referential.JurisdictionPack;
import com.skyrocket.core.referential.JurisdictionPacks;
import com.skyrocket.core.support.IntegrationTest;
import com.skyrocket.kernel.money.RoundingRule;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.function.Supplier;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Le contrat règle ses quittances (§5.6, §5.8) : l'émission émet tout l'échéancier, la résiliation annule les échéances
 * à venir et rembourse la ristourne qui les dépasse, l'annulation rembourse ce qui a été payé, et chaque échéance
 * payée ou remboursement effectué a sa quittance PDF parmi les documents du contrat.
 */
class PolicyInvoicingTest extends IntegrationTest {

    @Autowired
    PolicyLifecycle lifecycle;

    @Autowired
    PolicyService policies;

    @Autowired
    PolicyLedger ledger;

    @Autowired
    Invoices invoices;

    @Autowired
    QuoteService quotes;

    @Autowired
    PaymentService payments;

    @Autowired
    CashDesk desk;

    @Autowired
    MemoryMessageBox box;

    @Autowired
    JurisdictionPacks packs;

    @Autowired
    TransactionTemplate transactions;

    private record Issued(BillingFixtures fixtures, Policy policy) {

        <T> T as(Supplier<T> work) {
            return fixtures.as(work);
        }

        LocalDate start() {
            return policy.startsAt().atZone(ZoneOffset.UTC).toLocalDate();
        }
    }

    /** Contrat trimestriel émis, la première échéance payée en espèces, prenant effet au jour donné. */
    private Issued issued(LocalDate effect) {
        BillingFixtures fixtures = BillingFixtures.withInstalments(quotes, box, "TRIMESTRIEL");
        Quote ready = fixtures.ready(effect);
        fixtures.as(() -> desk.current(AGENT).orElseGet(() -> desk.open(AGENT, BigDecimal.ZERO)));
        fixtures.as(() -> payments.request(AGENT, ready.id(),
                new PaymentInput("CASH", null, null, null, "Mamadou Diallo")));
        return new Issued(fixtures, fixtures.as(() -> policies.bind(AGENT, ready.id(), ANY)));
    }

    private Issued issued() {
        return issued(LocalDate.now(ZoneOffset.UTC).plusDays(10));
    }

    private List<Invoice> invoicesOf(Issued issued) {
        return issued.as(() -> policies.invoices(AGENT, issued.policy().id()));
    }

    private static List<Invoice> refunds(List<Invoice> invoices) {
        return invoices.stream().filter(invoice -> invoice.kind() == InvoiceKind.REFUND).toList();
    }

    private RoundingRule rounding(Policy policy) {
        PackRef pack = policy.price().pack();
        return packs.all().stream()
                .filter(candidate -> candidate.jurisdiction().equals(pack.jurisdiction())
                        && candidate.version().equals(pack.version()))
                .map(JurisdictionPack::invoiceRounding)
                .findFirst().orElse(null);
    }

    private static List<String> kinds(List<StoredDocument> documents) {
        return documents.stream().map(StoredDocument::kind).toList();
    }

    @Test
    void l_emission_emet_tout_l_echeancier() {
        Issued issued = issued();

        List<Invoice> issuedInvoices = invoicesOf(issued);

        assertThat(issuedInvoices).extracting(Invoice::kind).containsOnly(InvoiceKind.PREMIUM);
        assertThat(issuedInvoices).extracting(Invoice::instalment).containsExactly(1, 2, 3, 4);
        assertThat(issuedInvoices).extracting(Invoice::status).containsExactly(InvoiceStatus.PAID,
                InvoiceStatus.ISSUED, InvoiceStatus.ISSUED, InvoiceStatus.ISSUED);
        assertThat(issuedInvoices).extracting(Invoice::partyId).containsOnly(issued.policy().partyId());
    }

    @Test
    void la_resiliation_annule_les_echeances_a_venir() {
        Issued issued = issued();
        Policy policy = issued.policy();
        LocalDate effect = issued.start().plusDays(30);
        List<Invoice> before = invoicesOf(issued);

        CancellationSimulation simulation = issued.as(() -> lifecycle.simulateCancellation(AGENT, policy.id(), effect,
                CancellationReason.VEHICLE_SOLD));

        Lines expected = InvoiceSettlement.onCancellation(before, effect, simulation.refund().amount(),
                rounding(policy)).refund();
        assertThat(simulation.cancelledInvoices()).isEqualTo(3);
        assertThat(expected).isNotNull();
        assertThat(simulation.refundDue()).isEqualTo(expected);
        assertThat(invoicesOf(issued)).isEqualTo(before);

        issued.as(() -> lifecycle.cancel(AGENT, policy.id(), ANY, effect, CancellationReason.VEHICLE_SOLD, null));

        List<Invoice> after = invoicesOf(issued);
        assertThat(after.subList(0, 4)).extracting(Invoice::status).containsExactly(InvoiceStatus.PAID,
                InvoiceStatus.CANCELLED, InvoiceStatus.CANCELLED, InvoiceStatus.CANCELLED);
        assertThat(refunds(after)).singleElement().satisfies(refund -> {
            assertThat(refund.status()).isEqualTo(InvoiceStatus.ISSUED);
            assertThat(refund.total()).isEqualByComparingTo(expected.total());
            assertThat(refund.netPremium()).isEqualByComparingTo(expected.netPremium());
        });
        assertThat(issued.as(() -> ledger.transactions(policy.id())).getLast().refund())
                .isEqualByComparingTo(simulation.refund().amount());

        Issued unpaid = issued();
        LocalDate unpaidEffect = unpaid.start().plusDays(30);
        unpaid.as(() -> lifecycle.cancel(ADMIN, unpaid.policy().id(), ANY, unpaidEffect,
                CancellationReason.NON_PAYMENT, null));
        List<Invoice> unpaidAfter = invoicesOf(unpaid);
        assertThat(refunds(unpaidAfter)).isEmpty();
        assertThat(unpaidAfter).extracting(Invoice::status).containsExactly(InvoiceStatus.PAID,
                InvoiceStatus.CANCELLED, InvoiceStatus.CANCELLED, InvoiceStatus.CANCELLED);
    }

    @Test
    void l_annulation_d_un_contrat_fractionne_rembourse_le_paye() {
        Issued issued = issued(LocalDate.now(ZoneOffset.UTC).plusDays(5));
        Policy policy = issued.policy();
        Invoice first = invoicesOf(issued).getFirst();

        AnnulmentSimulation simulation = issued.as(() -> lifecycle.simulateAnnulment(AGENT, policy.id(),
                AnnulmentReason.ISSUANCE_ERROR));
        assertThat(simulation.refund()).isEqualByComparingTo(first.total());
        assertThat(simulation.cancelledInvoices()).isEqualTo(3);
        assertThat(simulation.refundDue().total()).isEqualByComparingTo(first.total());

        issued.as(() -> lifecycle.annul(AGENT, policy.id(), ANY, AnnulmentReason.ISSUANCE_ERROR, null));

        List<Invoice> after = invoicesOf(issued);
        assertThat(after.subList(0, 4)).extracting(Invoice::status).containsExactly(InvoiceStatus.PAID,
                InvoiceStatus.CANCELLED, InvoiceStatus.CANCELLED, InvoiceStatus.CANCELLED);
        assertThat(refunds(after)).singleElement().satisfies(refund -> {
            assertThat(refund.total()).isEqualByComparingTo(first.total());
            assertThat(refund.taxes()).isEqualByComparingTo(first.taxes());
        });
        assertThat(issued.as(() -> ledger.transactions(policy.id())).getLast().refund())
                .isEqualByComparingTo(first.total());

        Issued voided = issued(LocalDate.now(ZoneOffset.UTC).plusDays(5));
        voided.as(() -> lifecycle.annul(ADMIN, voided.policy().id(), ANY, AnnulmentReason.NULLITY, null));
        List<Invoice> voidedAfter = invoicesOf(voided);
        assertThat(refunds(voidedAfter)).isEmpty();
        assertThat(voidedAfter).extracting(Invoice::status).containsExactly(InvoiceStatus.PAID,
                InvoiceStatus.CANCELLED, InvoiceStatus.CANCELLED, InvoiceStatus.CANCELLED);
    }

    @Test
    void le_paiement_d_une_echeance_rend_sa_quittance() {
        Issued issued = issued();
        Invoice second = invoicesOf(issued).get(1);
        PaymentRequest transfer = issued.fixtures().transferFor(payments, second, true);

        issued.as(() -> transactions.execute(status -> invoices.markPaid(transfer, Instant.now())));

        List<StoredDocument> documents = issued.as(() -> policies.documents(AGENT, issued.policy().id()));
        assertThat(kinds(documents)).containsOnlyOnce("INSTALMENT_RECEIPT");
        StoredDocument receipt = documents.stream().filter(document -> document.kind().equals("INSTALMENT_RECEIPT"))
                .findFirst().orElseThrow();
        assertThat(receipt.fileName()).isEqualTo(second.number() + "-quittance.pdf");
        assertThat(invoicesOf(issued).get(1).documentId()).isEqualTo(receipt.id());
    }

    @Test
    void le_remboursement_enregistre_rend_sa_quittance() {
        Issued issued = issued();
        issued.as(() -> lifecycle.cancel(AGENT, issued.policy().id(), ANY, issued.start().plusDays(30),
                CancellationReason.VEHICLE_SOLD, null));
        Invoice refund = refunds(invoicesOf(issued)).getFirst();

        issued.as(() -> invoices.recordRefund(ADMIN, refund.id(), ANY, "BANK_TRANSFER", "VIR-REMB-1", null,
                Instant.now()));

        List<StoredDocument> documents = issued.as(() -> policies.documents(AGENT, issued.policy().id()));
        StoredDocument receipt = documents.stream().filter(document -> document.kind().equals("REFUND_RECEIPT"))
                .findFirst().orElseThrow();
        assertThat(receipt.fileName()).isEqualTo(refund.number() + "-quittance-remboursement.pdf");
        assertThat(refunds(invoicesOf(issued)).getFirst().documentId()).isEqualTo(receipt.id());
    }
}
