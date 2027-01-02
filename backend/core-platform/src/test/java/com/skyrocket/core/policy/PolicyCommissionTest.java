package com.skyrocket.core.policy;

import static com.skyrocket.core.billing.BillingFixtures.ADMIN;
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
import com.skyrocket.core.billing.InvoiceKind;
import com.skyrocket.core.billing.Invoices;
import com.skyrocket.core.billing.PaymentRequest;
import com.skyrocket.core.billing.PaymentInput;
import com.skyrocket.core.billing.PaymentService;
import com.skyrocket.core.messaging.internal.MemoryMessageBox;
import com.skyrocket.core.org.CommissionAcquisition;
import com.skyrocket.core.product.ProductOffers;
import com.skyrocket.core.quote.Quote;
import com.skyrocket.core.quote.QuoteService;
import com.skyrocket.core.support.IntegrationTest;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.event.ApplicationEvents;
import org.springframework.test.context.event.RecordApplicationEvents;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.node.JsonNodeFactory;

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

    @Autowired
    Invoices invoices;

    @Autowired
    TransactionTemplate transactions;

    @Autowired
    PolicyLifecycle lifecycle;

    @Autowired
    PolicyRenewals renewals;

    private record Issued(BillingFixtures fixtures, Policy policy) {

        <T> T as(Supplier<T> work) {
            return fixtures.as(work);
        }

        UUID id() {
            return policy.id();
        }

        LocalDate start() {
            return policy.startsAt().atZone(ZoneOffset.UTC).toLocalDate();
        }
    }

    private static BigDecimal total(List<CommissionLine> lines) {
        return lines.stream().filter(line -> line.status() == CommissionStatus.ACQUIRED).map(CommissionLine::amount)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    private static List<CommissionLine> on(List<CommissionLine> lines, Invoice invoice) {
        return lines.stream().filter(line -> line.invoiceId().equals(invoice.id())).toList();
    }

    private static Invoice refundOf(List<Invoice> invoices) {
        return invoices.stream().filter(invoice -> invoice.kind() == InvoiceKind.REFUND).findFirst().orElseThrow();
    }

    /**
     * Contrat trimestriel émis par « agent », la première échéance payée en espèces, l'agent rattaché à l'organisation
     * {@code code} de nature {@code kind}, de règle {@code acquisition} ({@code null} : sans règle).
     */
    private Issued issued(String code, String kind, String acquisition) {
        return issued(BillingFixtures.withInstalments(quotes, box, "TRIMESTRIEL"), code, kind, acquisition,
                LocalDate.now(ZoneOffset.UTC).plusDays(10));
    }

    private Issued issued(BillingFixtures fixtures, String code, String kind, String acquisition, LocalDate effect) {
        CommissionFixtures.seller(fixtures.tenant, "agent", code, kind, "Organisation " + code, acquisition);
        Quote ready = fixtures.ready(effect);
        fixtures.as(() -> desk.current(AGENT).orElseGet(() -> desk.open(AGENT, BigDecimal.ZERO)));
        fixtures.as(() -> payments.request(AGENT, ready.id(),
                new PaymentInput("CASH", null, null, null, "Mamadou Diallo")));
        return new Issued(fixtures, fixtures.as(() -> policies.bind(AGENT, ready.id(), ANY)));
    }

    private List<CommissionLine> lines(Issued issued) {
        return issued.as(() -> commissions.forSubject(issued.policy().id()));
    }

    /** Contrat annuel déclaré par questionnaire (immatriculation RC-1234-A), payé en espèces, effet dans dix jours. */
    private Issued declared(String code, String kind, String acquisition) {
        return issued(BillingFixtures.withQuestionnaire(quotes, box, "RC-1234-A"), code, kind, acquisition,
                LocalDate.now(ZoneOffset.UTC).plusDays(10));
    }

    private List<Invoice> invoicesOf(Issued issued) {
        return issued.as(() -> policies.invoices(AGENT, issued.policy().id()));
    }

    private BigDecimal expectedRate(Issued issued, String channel) {
        return expectedRate(issued, issued.policy(), channel);
    }

    private BigDecimal expectedRate(Issued issued, Policy policy, String channel) {
        return issued.as(() -> CommissionRules.effectiveRate(policy.price().coverages(),
                offers.commissions(policy.productCode(), policy.versionNumber()), channel, category -> Optional.empty()));
    }

    @Test
    void a_l_emission_chaque_echeance_a_sa_ligne_acquise_sous_la_regle_emission() {
        Issued issued = issued("AG-1", "GENERAL_AGENT", "ISSUANCE");
        BigDecimal rate = expectedRate(issued, "GENERAL_AGENT");
        LocalDate today = issued.policy().issuedAt().atZone(ZoneOffset.UTC).toLocalDate();

        List<CommissionLine> lines = lines(issued);
        List<Invoice> invoices = invoicesOf(issued);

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

    @Test
    void le_paiement_d_une_echeance_acquiert_sa_ligne() {
        Issued issued = issued("AG-1", "GENERAL_AGENT", "COLLECTION");
        Invoice second = invoicesOf(issued).get(1);
        PaymentRequest transfer = issued.fixtures().transferFor(payments, second, true);
        Instant paidAt = Instant.now();

        issued.as(() -> transactions.execute(status -> invoices.markPaid(transfer, paidAt)));

        List<CommissionLine> lines = lines(issued);
        assertThat(lines).extracting(CommissionLine::status).containsExactly(CommissionStatus.ACQUIRED,
                CommissionStatus.ACQUIRED, CommissionStatus.PENDING, CommissionStatus.PENDING);
        assertThat(lines.get(1).acquiredOn()).isEqualTo(paidAt.atZone(ZoneOffset.UTC).toLocalDate());
        assertThat(lines.subList(2, 4)).extracting(CommissionLine::acquiredOn).containsOnlyNulls();
        assertThat(events.stream(CommissionComputed.class)
                .filter(event -> event.lineId().equals(lines.get(1).id()))
                .map(CommissionComputed::status)).containsExactly(CommissionStatus.PENDING, CommissionStatus.ACQUIRED);
    }

    @Test
    void la_resiliation_annule_les_lignes_en_attente_et_reprend_le_remboursement() {
        Issued issued = issued("AG-1", "GENERAL_AGENT", "COLLECTION");
        LocalDate effect = issued.start().plusDays(30);

        issued.as(() -> lifecycle.cancel(AGENT, issued.id(), ANY, effect, CancellationReason.VEHICLE_SOLD, null));

        List<Invoice> after = invoicesOf(issued);
        Invoice refund = refundOf(after);
        List<CommissionLine> lines = lines(issued);
        BigDecimal rate = lines.getFirst().rate();
        assertThat(lines.subList(1, 4)).extracting(CommissionLine::status).containsOnly(CommissionStatus.CANCELLED);
        assertThat(lines.subList(1, 4)).extracting(CommissionLine::acquiredOn).containsOnlyNulls();
        assertThat(on(lines, refund)).singleElement().satisfies(reversal -> {
            assertThat(reversal.status()).isEqualTo(CommissionStatus.ACQUIRED);
            assertThat(reversal.base()).isEqualByComparingTo(refund.netPremium().negate());
            assertThat(reversal.amount()).isNegative();
            assertThat(reversal.rate()).isEqualByComparingTo(rate);
            assertThat(reversal.reverses()).isNull();
        });
        BigDecimal kept = after.getFirst().netPremium().subtract(refund.netPremium());
        assertThat(total(lines).subtract(CommissionRules.amount(kept, rate, 0)).abs())
                .isLessThanOrEqualTo(BigDecimal.valueOf(2));
    }

    @Test
    void sous_la_regle_emission_la_resiliation_reprend_les_echeances_annulees() {
        Issued issued = issued("AG-1", "GENERAL_AGENT", "ISSUANCE");
        List<CommissionLine> issuedLines = lines(issued);
        LocalDate effect = issued.start().plusDays(30);

        issued.as(() -> lifecycle.cancel(AGENT, issued.id(), ANY, effect, CancellationReason.VEHICLE_SOLD, null));

        List<Invoice> after = invoicesOf(issued);
        Invoice refund = refundOf(after);
        List<CommissionLine> lines = lines(issued);
        List<CommissionLine> reversals = lines.stream().filter(line -> line.reverses() != null).toList();
        assertThat(reversals).extracting(CommissionLine::reverses).containsExactly(issuedLines.get(1).id(),
                issuedLines.get(2).id(), issuedLines.get(3).id());
        for (CommissionLine reversal : reversals) {
            CommissionLine reversed = issuedLines.stream().filter(line -> line.id().equals(reversal.reverses()))
                    .findFirst().orElseThrow();
            assertThat(reversal.status()).isEqualTo(CommissionStatus.ACQUIRED);
            assertThat(reversal.acquiredOn()).isNotNull();
            assertThat(reversal.invoiceId()).isEqualTo(reversed.invoiceId());
            assertThat(reversal.base()).isEqualByComparingTo(reversed.base().negate());
            assertThat(reversal.amount()).isEqualByComparingTo(reversed.amount().negate());
        }
        assertThat(issuedLines).extracting(CommissionLine::id).allSatisfy(id -> assertThat(lines.stream()
                .filter(line -> line.id().equals(id)).findFirst().orElseThrow().status())
                .isEqualTo(CommissionStatus.ACQUIRED));
        assertThat(on(lines, refund)).singleElement().satisfies(line -> assertThat(line.amount()).isNegative());
        BigDecimal rate = issuedLines.getFirst().rate();
        BigDecimal kept = after.getFirst().netPremium().subtract(refund.netPremium());
        assertThat(total(lines).subtract(CommissionRules.amount(kept, rate, 0)).abs())
                .isLessThanOrEqualTo(BigDecimal.valueOf(lines.size()));
        assertThat(events.stream(CommissionComputed.class)
                .filter(event -> event.subjectId().equals(issued.id()) && event.amount().signum() < 0)).hasSize(4);
    }

    @Test
    void l_annulation_reprend_toute_la_commission() {
        Issued issued = issued(BillingFixtures.withInstalments(quotes, box, "TRIMESTRIEL"), "AG-1", "GENERAL_AGENT",
                "ISSUANCE", LocalDate.now(ZoneOffset.UTC).plusDays(5));

        issued.as(() -> lifecycle.annul(AGENT, issued.id(), ANY, AnnulmentReason.ISSUANCE_ERROR, null));

        List<CommissionLine> lines = lines(issued);
        assertThat(lines).hasSize(8);
        assertThat(lines).extracting(CommissionLine::status).containsOnly(CommissionStatus.ACQUIRED);
        assertThat(total(lines)).isEqualByComparingTo(BigDecimal.ZERO);
    }

    @Test
    void un_avenant_a_prime_complementaire_a_sa_ligne() {
        Issued issued = declared("AG-1", "GENERAL_AGENT", "COLLECTION");
        LocalDate effect = issued.start().plusDays(30);

        Policy endorsed = issued.as(() -> lifecycle.endorse(AGENT, issued.id(), ANY, new EndorsementInput(effect,
                EndorsementReason.RISK_CHANGE, null, null,
                Map.of("puissanceFiscale", JsonNodeFactory.instance.numberNode(9)), null)));

        Invoice premium = invoicesOf(issued).stream()
                .filter(invoice -> invoice.kind() == InvoiceKind.PREMIUM && invoice.endorsement() != null)
                .findFirst().orElseThrow();
        BigDecimal rate = expectedRate(issued, endorsed, "GENERAL_AGENT");
        assertThat(on(lines(issued), premium)).singleElement().satisfies(line -> {
            assertThat(line.base()).isPositive().isEqualByComparingTo(premium.netPremium());
            assertThat(line.rate()).isEqualByComparingTo(rate);
            assertThat(line.amount()).isEqualByComparingTo(CommissionRules.amount(premium.netPremium(), rate, 0));
            assertThat(line.status()).isEqualTo(CommissionStatus.PENDING);
            assertThat(line.intermediary()).isEqualTo("AG-1");
        });
    }

    @Test
    void un_avenant_a_ristourne_a_sa_reprise() {
        Issued issued = declared("AG-1", "GENERAL_AGENT", "COLLECTION");
        LocalDate effect = issued.start().plusDays(60);

        Policy endorsed = issued.as(() -> lifecycle.endorse(ADMIN, issued.id(), ANY, new EndorsementInput(effect,
                EndorsementReason.RISK_CHANGE, null, null,
                Map.of("zone", JsonNodeFactory.instance.stringNode("INTERIEUR")), null)));

        Invoice refund = refundOf(invoicesOf(issued));
        BigDecimal rate = expectedRate(issued, endorsed, "GENERAL_AGENT");
        assertThat(on(lines(issued), refund)).singleElement().satisfies(line -> {
            assertThat(line.base()).isNegative().isEqualByComparingTo(refund.netPremium().negate());
            assertThat(line.rate()).isEqualByComparingTo(rate);
            assertThat(line.amount()).isEqualByComparingTo(CommissionRules.amount(refund.netPremium().negate(), rate,
                    0));
            assertThat(line.status()).isEqualTo(CommissionStatus.ACQUIRED);
            assertThat(line.acquiredOn()).isNotNull();
        });
    }

    @Test
    void le_terme_renouvele_a_ses_lignes_a_l_intermediaire_d_origine() {
        Issued issued = issued(BillingFixtures.withInstalments(quotes, box, "SEMESTRIEL"), "AG-1", "GENERAL_AGENT",
                "COLLECTION", LocalDate.now(ZoneOffset.UTC).plusDays(10));
        CommissionFixtures.seller(issued.fixtures().tenant, "agent", "CO-2", "BROKER", "Courtier 2", null);

        issued.as(() -> renewals.prepare(AGENT, issued.id(), ANY, new RenewalInput(Map.of(), null)));

        List<Invoice> term = invoicesOf(issued).stream().filter(invoice -> Integer.valueOf(2).equals(invoice.term()))
                .toList();
        Set<UUID> termIds = term.stream().map(Invoice::id).collect(java.util.stream.Collectors.toSet());
        List<CommissionLine> termLines = lines(issued).stream().filter(line -> termIds.contains(line.invoiceId()))
                .toList();
        assertThat(term).hasSize(2);
        assertThat(termLines).hasSize(2);
        assertThat(termLines).extracting(CommissionLine::intermediary).containsOnly("AG-1");
        assertThat(termLines).extracting(CommissionLine::channel).containsOnly("GENERAL_AGENT");
        assertThat(termLines).extracting(CommissionLine::status).containsOnly(CommissionStatus.PENDING);

        issued.as(() -> renewals.prepare(AGENT, issued.id(), ANY, new RenewalInput(Map.of(), null)));

        assertThat(lines(issued).stream().filter(line -> termIds.contains(line.invoiceId())))
                .extracting(CommissionLine::status).containsOnly(CommissionStatus.CANCELLED);
        assertThat(lines(issued)).filteredOn(line -> line.status() == CommissionStatus.PENDING).hasSize(3)
                .extracting(CommissionLine::intermediary).containsOnly("AG-1");
    }
}
