package com.skyrocket.core.policy;

import static com.skyrocket.core.billing.BillingFixtures.AGENT;
import static com.skyrocket.core.billing.BillingFixtures.ANY;
import static org.assertj.core.api.Assertions.assertThat;

import com.skyrocket.core.audit.AuditEntry;
import com.skyrocket.core.billing.BillingFixtures;
import com.skyrocket.core.billing.CashDesk;
import com.skyrocket.core.billing.CommissionComputed;
import com.skyrocket.core.billing.CommissionFixtures;
import com.skyrocket.core.billing.CommissionLine;
import com.skyrocket.core.billing.CommissionRules;
import com.skyrocket.core.billing.CommissionStatus;
import com.skyrocket.core.billing.Commissions;
import com.skyrocket.core.billing.Invoice;
import com.skyrocket.core.billing.PaymentInput;
import com.skyrocket.core.billing.PaymentService;
import com.skyrocket.core.messaging.internal.MemoryMessageBox;
import com.skyrocket.core.org.CommissionAcquisition;
import com.skyrocket.core.product.ProductOffers;
import com.skyrocket.core.quote.Quote;
import com.skyrocket.core.quote.QuoteService;
import com.skyrocket.core.support.IntegrationTest;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.function.Supplier;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.event.ApplicationEvents;
import org.springframework.test.context.event.RecordApplicationEvents;

/**
 * Commissions à l'émission du contrat (§5.8, ADR-0050) : le contrat est rattaché à l'organisation du vendeur et chaque
 * échéance de l'échéancier a sa ligne de commission, au taux effectif du canal, acquise ou en attente selon la règle
 * de l'intermédiaire ; une vente du siège ou d'un canal sans taux n'en a aucune.
 */
@RecordApplicationEvents
class PolicyCommissionTest extends IntegrationTest {

    @Autowired
    PolicyService policies;

    @Autowired
    Commissions commissions;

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
    ApplicationEvents events;

    private record Issued(BillingFixtures fixtures, Policy policy) {

        <T> T as(Supplier<T> work) {
            return fixtures.as(work);
        }
    }

    /**
     * Contrat trimestriel émis par « agent », la première échéance payée en espèces, l'agent rattaché à l'organisation
     * {@code code} de nature {@code kind}, de règle {@code acquisition} ({@code null} : sans règle).
     */
    private Issued issued(String code, String kind, String acquisition) {
        BillingFixtures fixtures = BillingFixtures.withInstalments(quotes, box, "TRIMESTRIEL");
        CommissionFixtures.seller(fixtures.tenant, "agent", code, kind, "Organisation " + code, acquisition);
        Quote ready = fixtures.ready();
        fixtures.as(() -> desk.current(AGENT).orElseGet(() -> desk.open(AGENT, BigDecimal.ZERO)));
        fixtures.as(() -> payments.request(AGENT, ready.id(),
                new PaymentInput("CASH", null, null, null, "Mamadou Diallo")));
        return new Issued(fixtures, fixtures.as(() -> policies.bind(AGENT, ready.id(), ANY)));
    }

    private List<CommissionLine> lines(Issued issued) {
        return issued.as(() -> commissions.forSubject(issued.policy().id()));
    }

    private List<Invoice> invoices(Issued issued) {
        return issued.as(() -> policies.invoices(AGENT, issued.policy().id()));
    }

    private BigDecimal expectedRate(Issued issued, String channel) {
        Policy policy = issued.policy();
        return issued.as(() -> CommissionRules.effectiveRate(policy.price().coverages(),
                offers.commissions(policy.productCode(), policy.versionNumber()), channel, category -> Optional.empty()));
    }

    @Test
    void a_l_emission_chaque_echeance_a_sa_ligne_acquise_sous_la_regle_emission() {
        Issued issued = issued("AG-1", "GENERAL_AGENT", "ISSUANCE");
        BigDecimal rate = expectedRate(issued, "GENERAL_AGENT");
        LocalDate today = issued.policy().issuedAt().atZone(ZoneOffset.UTC).toLocalDate();

        List<CommissionLine> lines = lines(issued);
        List<Invoice> invoices = invoices(issued);

        assertThat(rate).isPositive();
        assertThat(lines).hasSize(4);
        assertThat(issued.as(() -> commissions.intermediary(issued.policy().id()))).contains("AG-1");
        for (int i = 0; i < 4; i++) {
            CommissionLine line = lines.get(i);
            Invoice invoice = invoices.get(i);
            assertThat(line.invoiceId()).isEqualTo(invoice.id());
            assertThat(line.invoiceNumber()).isEqualTo(invoice.number());
            assertThat(line.subjectLabel()).isEqualTo(issued.policy().number());
            assertThat(line.intermediary()).isEqualTo("AG-1");
            assertThat(line.channel()).isEqualTo("GENERAL_AGENT");
            assertThat(line.productCode()).isEqualTo(issued.policy().productCode());
            assertThat(line.acquisition()).isEqualTo(CommissionAcquisition.ISSUANCE);
            assertThat(line.status()).isEqualTo(CommissionStatus.ACQUIRED);
            assertThat(line.acquiredOn()).isEqualTo(today);
            assertThat(line.rate()).isEqualByComparingTo(rate);
            assertThat(line.base()).isEqualByComparingTo(invoice.netPremium());
            assertThat(line.amount()).isEqualByComparingTo(CommissionRules.amount(invoice.netPremium(), rate, 0));
            assertThat(line.currency()).isEqualTo(invoice.currency());
            assertThat(line.reverses()).isNull();
        }
    }

    @Test
    void sous_la_regle_encaissement_seule_l_echeance_payee_est_acquise() {
        Issued issued = issued("AG-1", "GENERAL_AGENT", "COLLECTION");

        List<CommissionLine> lines = lines(issued);

        assertThat(lines).extracting(CommissionLine::status).containsExactly(CommissionStatus.ACQUIRED,
                CommissionStatus.PENDING, CommissionStatus.PENDING, CommissionStatus.PENDING);
        assertThat(lines).extracting(CommissionLine::acquisition).containsOnly(CommissionAcquisition.COLLECTION);
        assertThat(lines.getFirst().acquiredOn()).isNotNull();
        assertThat(lines.subList(1, 4)).extracting(CommissionLine::acquiredOn).containsOnlyNulls();
    }

    @Test
    void sans_regle_l_acquisition_est_a_l_encaissement() {
        Issued issued = issued("CO-1", "BROKER", null);

        List<CommissionLine> lines = lines(issued);

        assertThat(lines).hasSize(4);
        assertThat(lines).extracting(CommissionLine::acquisition).containsOnly(CommissionAcquisition.COLLECTION);
        assertThat(lines).extracting(CommissionLine::status).containsExactly(CommissionStatus.ACQUIRED,
                CommissionStatus.PENDING, CommissionStatus.PENDING, CommissionStatus.PENDING);
        assertThat(lines.getFirst().rate()).isEqualByComparingTo(expectedRate(issued, "BROKER"));
    }

    @Test
    void une_vente_du_siege_n_a_pas_de_commission() {
        Issued issued = issued("SIEGE", "HEAD_OFFICE", null);

        assertThat(issued.policy().status()).isEqualTo(PolicyStatus.IN_FORCE);
        assertThat(lines(issued)).isEmpty();
        assertThat(issued.as(() -> commissions.intermediary(issued.policy().id()))).isEmpty();
        assertThat(events.stream(CommissionComputed.class)
                .filter(event -> event.subjectId().equals(issued.policy().id()))).isEmpty();
    }

    @Test
    void un_canal_sans_taux_n_a_pas_de_commission() {
        Issued issued = issued("PV-1", "POINT_OF_SALE", "ISSUANCE");

        assertThat(lines(issued)).isEmpty();
        assertThat(issued.as(() -> policies.history(AGENT, issued.policy().id()))).extracting(AuditEntry::action)
                .doesNotContain("commission.computed");
    }

    @Test
    void chaque_ligne_publie_commission_computed_et_le_journal_trace_le_calcul() {
        Issued issued = issued("AG-1", "GENERAL_AGENT", "COLLECTION");
        List<CommissionLine> lines = lines(issued);

        List<CommissionComputed> computed = events.stream(CommissionComputed.class)
                .filter(event -> event.subjectId().equals(issued.policy().id())).toList();
        assertThat(computed).hasSize(4);
        assertThat(computed).extracting(CommissionComputed::lineId)
                .containsExactlyElementsOf(lines.stream().map(CommissionLine::id).toList());
        assertThat(computed).extracting(CommissionComputed::intermediary).containsOnly("AG-1");
        assertThat(computed).extracting(CommissionComputed::status).containsExactly(CommissionStatus.ACQUIRED,
                CommissionStatus.PENDING, CommissionStatus.PENDING, CommissionStatus.PENDING);
        assertThat(computed.getFirst().amount()).isEqualByComparingTo(lines.getFirst().amount());

        AuditEntry entry = issued.as(() -> policies.history(AGENT, issued.policy().id())).stream()
                .filter(candidate -> candidate.action().equals("commission.computed"))
                .findFirst().orElseThrow();
        assertThat(entry.objectLabel()).isEqualTo(issued.policy().number());
        assertThat(entry.details()).containsEntry("intermediary", "AG-1")
                .containsEntry("channel", "GENERAL_AGENT")
                .containsEntry("rate", lines.getFirst().rate().toPlainString())
                .containsEntry("acquisition", "COLLECTION")
                .containsEntry("lines", 4);
    }
}
