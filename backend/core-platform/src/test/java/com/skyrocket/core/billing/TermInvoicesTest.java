package com.skyrocket.core.billing;

import static com.skyrocket.core.billing.BillingFixtures.AGENT;
import static com.skyrocket.core.billing.BillingFixtures.ANY;
import static org.assertj.core.api.Assertions.assertThat;

import com.skyrocket.core.messaging.internal.MemoryMessageBox;
import com.skyrocket.core.policy.Policy;
import com.skyrocket.core.policy.PolicyService;
import com.skyrocket.core.product.ProductOffers;
import com.skyrocket.core.product.SalePrice;
import com.skyrocket.core.product.SaleRequest;
import com.skyrocket.core.quote.Quote;
import com.skyrocket.core.quote.QuoteService;
import com.skyrocket.core.support.IntegrationTest;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.function.Supplier;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.event.ApplicationEvents;
import org.springframework.test.context.event.RecordApplicationEvents;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Quittances d'un nouveau terme (§5.6, §5.7, §5.8) : l'échéancier du prix du renouvellement, émis sans paiement sous
 * le numéro du terme ; chaque échéance se paie comme une autre, et les échéances non payées d'un terme s'annulent.
 */
@RecordApplicationEvents
class TermInvoicesTest extends IntegrationTest {

    @Autowired
    Invoices invoices;

    @Autowired
    PolicyService policies;

    @Autowired
    ProductOffers offers;

    @Autowired
    QuoteService quotes;

    @Autowired
    PaymentService payments;

    @Autowired
    CashDesk desk;

    @Autowired
    MemoryMessageBox box;

    @Autowired
    TransactionTemplate transactions;

    @Autowired
    ApplicationEvents events;

    private record Issued(BillingFixtures fixtures, Policy policy) {

        <T> T as(Supplier<T> work) {
            return fixtures.as(work);
        }
    }

    private Issued issued() {
        BillingFixtures fixtures = BillingFixtures.withInstalments(quotes, box, "SEMESTRIEL");
        Quote ready = fixtures.ready(LocalDate.now(ZoneOffset.UTC));
        fixtures.as(() -> desk.current(AGENT).orElseGet(() -> desk.open(AGENT, BigDecimal.ZERO)));
        fixtures.as(() -> payments.request(AGENT, ready.id(),
                new PaymentInput("CASH", null, null, null, "Mamadou Diallo")));
        return new Issued(fixtures, fixtures.as(() -> policies.bind(AGENT, ready.id(), ANY)));
    }

    private static LocalDate next(Policy policy) {
        return policy.endsOn().plusDays(1);
    }

    private SalePrice repriced(Issued issued) {
        Policy policy = issued.policy();
        return issued.as(() -> offers.price(policy.productCode(), policy.versionNumber(),
                new SaleRequest(policy.plan(), policy.options(), policy.inputs(), next(policy))));
    }

    private List<Invoice> term(Issued issued, SalePrice price) {
        Policy policy = issued.policy();
        return issued.as(() -> transactions.execute(status -> invoices.issueTerm(AGENT, "POLICY", policy.id(),
                policy.number(), policy.partyId(), 2, price, next(policy), Instant.now())));
    }

    private Invoice payCash(Issued issued, Invoice invoice) {
        issued.as(() -> payments.request(AGENT,
                new PaymentInput("CASH", null, null, null, "Mamadou Diallo").forInvoice(invoice.id())));
        return issued.as(() -> invoices.find(invoice.id()));
    }

    @Test
    void l_echeancier_d_origine_est_le_premier_terme() {
        Issued issued = issued();

        assertThat(issued.as(() -> invoices.forSubject("POLICY", issued.policy().id())))
                .extracting(Invoice::term, Invoice::instalment)
                .containsExactly(org.assertj.core.groups.Tuple.tuple(1, 1), org.assertj.core.groups.Tuple.tuple(1, 2));
    }

    @Test
    void les_echeances_du_terme_sont_emises_sans_paiement() {
        Issued issued = issued();
        SalePrice price = repriced(issued);

        List<Invoice> issuedTerm = term(issued, price);

        assertThat(issuedTerm).hasSize(2);
        assertThat(issuedTerm).extracting(Invoice::term).containsOnly(2);
        assertThat(issuedTerm).extracting(Invoice::instalment).containsExactly(1, 2);
        assertThat(issuedTerm).extracting(Invoice::instalments).containsOnly(2);
        assertThat(issuedTerm).extracting(Invoice::status).containsOnly(InvoiceStatus.ISSUED);
        assertThat(issuedTerm.getFirst().dueDate()).isEqualTo(price.schedule().getFirst().dueDate());
        assertThat(issuedTerm.getFirst().dueDate()).isEqualTo(next(issued.policy()));
        assertThat(issuedTerm.getFirst().total()).isEqualByComparingTo(price.schedule().getFirst().amount());
        assertThat(issued.as(() -> invoices.forSubject("POLICY", issued.policy().id()))).hasSize(4);
    }

    @Test
    void une_echeance_du_terme_se_paie_comme_une_autre() {
        Issued issued = issued();
        Invoice first = term(issued, repriced(issued)).getFirst();

        Invoice paid = payCash(issued, first);

        assertThat(paid.status()).isEqualTo(InvoiceStatus.PAID);
        assertThat(events.stream(InvoicePaid.class))
                .contains(new InvoicePaid(first.id(), issued.policy().id(), first.number(), 1, 2));
    }

    @Test
    void annuler_le_terme_laisse_les_quittances_payees() {
        Issued issued = issued();
        List<Invoice> issuedTerm = term(issued, repriced(issued));
        payCash(issued, issuedTerm.getFirst());

        List<Invoice> cancelled = issued.as(() -> transactions.execute(status -> invoices.cancelTerm(AGENT,
                issued.policy().id(), 2, "Proposition de renouvellement revue", Instant.now())));

        assertThat(cancelled).extracting(Invoice::id).containsExactly(issuedTerm.get(1).id());
        assertThat(cancelled).extracting(Invoice::status).containsOnly(InvoiceStatus.CANCELLED);
        assertThat(cancelled.getFirst().cancelReason()).isEqualTo("Proposition de renouvellement revue");
        List<Invoice> all = issued.as(() -> invoices.forSubject("POLICY", issued.policy().id()));
        assertThat(all).filteredOn(invoice -> invoice.term() == 2)
                .extracting(Invoice::status).containsExactly(InvoiceStatus.PAID, InvoiceStatus.CANCELLED);
        assertThat(all).filteredOn(invoice -> invoice.term() == 1)
                .extracting(Invoice::status).containsExactly(InvoiceStatus.PAID, InvoiceStatus.ISSUED);
    }

    @Test
    void un_terme_annule_se_reemet() {
        Issued issued = issued();
        SalePrice price = repriced(issued);
        term(issued, price);
        issued.as(() -> transactions.execute(status -> invoices.cancelTerm(AGENT, issued.policy().id(), 2,
                "Proposition de renouvellement revue", Instant.now())));

        List<Invoice> again = term(issued, price);

        assertThat(again).extracting(Invoice::status).containsOnly(InvoiceStatus.ISSUED);
        assertThat(issued.as(() -> invoices.forSubject("POLICY", issued.policy().id()))).hasSize(6);
    }
}
