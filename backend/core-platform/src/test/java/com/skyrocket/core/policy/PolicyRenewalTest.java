package com.skyrocket.core.policy;

import static com.skyrocket.core.billing.BillingFixtures.ADMIN;
import static com.skyrocket.core.billing.BillingFixtures.AGENT;
import static com.skyrocket.core.billing.BillingFixtures.ANY;
import static com.skyrocket.core.billing.BillingFixtures.BROKER;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.assertj.core.api.Assertions.tuple;

import com.skyrocket.core.audit.AuditEntry;
import com.skyrocket.core.billing.BillingFixtures;
import com.skyrocket.core.billing.CashDesk;
import com.skyrocket.core.billing.Invoice;
import com.skyrocket.core.billing.InvoiceStatus;
import com.skyrocket.core.billing.PaymentInput;
import com.skyrocket.core.billing.PaymentService;
import com.skyrocket.core.messaging.internal.MemoryMessageBox;
import com.skyrocket.core.product.ProductOffers;
import com.skyrocket.core.product.SalePrice;
import com.skyrocket.core.product.SaleRequest;
import com.skyrocket.core.product.studio.PublishedProducts;
import com.skyrocket.core.quote.Quote;
import com.skyrocket.core.quote.QuoteService;
import com.skyrocket.core.support.IntegrationTest;
import com.skyrocket.core.support.OwnerDatabase;
import com.skyrocket.kernel.error.BusinessException;
import com.skyrocket.kernel.error.ErrorCode;
import com.skyrocket.kernel.error.FieldViolation;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.LongConsumer;
import java.util.function.Supplier;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.JsonNodeFactory;
import tools.jackson.databind.node.ObjectNode;

/**
 * Proposition de renouvellement (§5.7) : la simulation ne change rien ; la proposition re-tarifie le risque sur la
 * version de renouvellement à la date du nouveau terme et en émet les échéances, sans paiement ; le non-renouvellement
 * se trace par une transaction du lendemain du terme. Préavis de 400 jours en test : un contrat annuel émis aujourd'hui
 * est dans la fenêtre.
 */
class PolicyRenewalTest extends IntegrationTest {

    private static final JsonNodeFactory JSON = JsonNodeFactory.instance;

    @Autowired
    PolicyRenewals renewals;

    @Autowired
    RenewalRepository repository;

    @Autowired
    PolicyLifecycle lifecycle;

    @Autowired
    PolicyService policies;

    @Autowired
    PolicyLedger ledger;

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

    private record Issued(BillingFixtures fixtures, Policy policy) {

        <T> T as(Supplier<T> work) {
            return fixtures.as(work);
        }

        UUID id() {
            return policy.id();
        }

        LocalDate start() {
            return policy.termStartsOn();
        }

        LocalDate next() {
            return policy.endsOn().plusDays(1);
        }
    }

    private Issued issued(BillingFixtures fixtures, LocalDate effect) {
        Quote ready = fixtures.ready(effect);
        fixtures.as(() -> desk.current(AGENT).orElseGet(() -> desk.open(AGENT, BigDecimal.ZERO)));
        fixtures.as(() -> payments.request(AGENT, ready.id(),
                new PaymentInput("CASH", null, null, null, "Mamadou Diallo")));
        return new Issued(fixtures, fixtures.as(() -> policies.bind(AGENT, ready.id(), ANY)));
    }

    /** Contrat annuel payé par semestre (sans questionnaire, remise à 0), effet dans dix jours. */
    private Issued semiannual() {
        return issued(BillingFixtures.withInstalments(quotes, box, "SEMESTRIEL"),
                LocalDate.now(ZoneOffset.UTC).plusDays(10));
    }

    /** Contrat annuel déclaré par questionnaire (immatriculation RC-1234-A), effet dans dix jours. */
    private Issued declared(boolean rules) {
        return issued(BillingFixtures.withQuestionnaire(quotes, box, "RC-1234-A", rules),
                LocalDate.now(ZoneOffset.UTC).plusDays(10));
    }

    private static RenewalInput same() {
        return new RenewalInput(Map.of(), null);
    }

    private static RenewalInput with(String code, JsonNode value) {
        return new RenewalInput(Map.of(code, value), null);
    }

    private SalePrice repriced(Issued issued, Map<String, JsonNode> inputs) {
        Policy policy = issued.policy();
        return issued.as(() -> offers.price(policy.productCode(), policy.versionNumber(),
                new SaleRequest(policy.plan(), policy.options(), inputs, issued.next())));
    }

    private List<Invoice> invoicesOf(Issued issued) {
        return issued.as(() -> policies.invoices(AGENT, issued.id()));
    }

    private List<Invoice> term(Issued issued, int term) {
        return invoicesOf(issued).stream().filter(invoice -> Integer.valueOf(term).equals(invoice.term())).toList();
    }

    private Policy reread(Issued issued) {
        return issued.as(() -> policies.find(AGENT, issued.id()));
    }

    private List<String> history(Issued issued) {
        return issued.as(() -> policies.history(AGENT, issued.id())).stream().map(AuditEntry::action).toList();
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

    private static void delegate(UUID tenant, String username, boolean canCancel) {
        OwnerDatabase.execute(
                """
                insert into org.delegation (tenant_id, holder_type, holder, valid_from, powers, status, proposed_by,
                                            decided_by, decided_at)
                values ('%s', 'USER', '%s', date '2026-01-01',
                        '{"products": ["AUTO-PART-GN"], "maxSumInsured": null, "maxDiscountPercent": "0",
                          "referralLevel": 0, "canIssue": true, "canCancel": %s, "maxClaimPayment": "0"}',
                        'APPROVED', 'adm', 'adm2', now())
                """.formatted(tenant, username, canCancel));
    }

    @Test
    void la_simulation_ne_change_rien_et_donne_la_periode_suivante() {
        Issued issued = semiannual();
        Policy policy = issued.policy();
        List<Invoice> before = invoicesOf(issued);

        RenewalSimulation simulation = issued.as(() -> renewals.simulate(AGENT, issued.id(), same()));

        RenewalTerms.Period next = RenewalTerms.next(policy.endsOn(), 12);
        assertThat(simulation.term()).isEqualTo(2);
        assertThat(simulation.mode()).isEqualTo(RenewalMode.TACIT);
        assertThat(simulation.startsOn()).isEqualTo(issued.next()).isEqualTo(next.startsOn());
        assertThat(simulation.endsOn()).isEqualTo(next.endsOn());
        assertThat(simulation.versionBefore()).isEqualTo(policy.versionNumber());
        assertThat(simulation.versionAfter()).isEqualTo(policy.versionNumber());
        assertThat(simulation.priceBefore()).isEqualTo(policy.price());
        assertThat(simulation.priceAfter()).isEqualTo(repriced(issued, policy.inputs()));
        assertThat(simulation.changes()).isEmpty();
        assertThat(simulation.warnings()).isEmpty();
        assertThat(simulation.offer().versionNumber()).isEqualTo(policy.versionNumber());
        assertThat(reread(issued).version()).isEqualTo(policy.version());
        assertThat(invoicesOf(issued)).isEqualTo(before);
        assertThat(issued.as(() -> renewals.current(AGENT, issued.id()))).isEmpty();
        assertThat(issued.as(() -> ledger.transactions(issued.id()))).hasSize(1);
    }

    @Test
    void preparer_emet_les_echeances_du_terme_suivant() {
        Issued issued = semiannual();
        Policy policy = issued.policy();
        SalePrice expected = repriced(issued, policy.inputs());
        assertThat(issued.as(() -> lifecycle.allowedActions(AGENT, policy)))
                .contains("preparePolicyRenewal", "declinePolicyRenewal");

        PolicyRenewal renewal = issued.as(() -> renewals.prepare(AGENT, issued.id(), ANY, same()));

        assertThat(renewal.id()).isNotNull();
        assertThat(renewal.policyId()).isEqualTo(issued.id());
        assertThat(renewal.term()).isEqualTo(2);
        assertThat(renewal.state()).isEqualTo(RenewalState.PROPOSED);
        assertThat(renewal.mode()).isEqualTo(RenewalMode.TACIT);
        assertThat(renewal.startsOn()).isEqualTo(issued.next());
        assertThat(renewal.endsOn()).isEqualTo(RenewalTerms.next(policy.endsOn(), 12).endsOn());
        assertThat(renewal.versionNumber()).isEqualTo(policy.versionNumber());
        assertThat(renewal.plan()).isEqualTo(policy.plan());
        assertThat(renewal.options()).isEqualTo(policy.options());
        assertThat(renewal.inputs()).isEqualTo(policy.inputs());
        assertThat(renewal.changes()).isEmpty();
        assertThat(renewal.price()).usingRecursiveComparison()
                .withComparatorForType(BigDecimal::compareTo, BigDecimal.class).isEqualTo(expected);
        assertThat(renewal.preparedBy()).isEqualTo(AGENT.username());
        assertThat(renewal.decidedAt()).isNull();
        assertThat(issued.as(() -> renewals.current(AGENT, issued.id()))).contains(renewal);
        List<Invoice> next = term(issued, 2);
        assertThat(next).extracting(Invoice::instalment, Invoice::status).containsExactly(
                tuple(1, InvoiceStatus.ISSUED), tuple(2, InvoiceStatus.ISSUED));
        assertThat(next.getFirst().dueDate()).isEqualTo(issued.next());
        assertThat(next).extracting(Invoice::total).usingElementComparator(BigDecimal::compareTo)
                .containsExactlyElementsOf(expected.schedule().stream().map(SalePrice.SaleInstalment::amount)
                        .toList());
        assertThat(term(issued, 1)).hasSize(2);
        Policy after = reread(issued);
        assertThat(after.version()).isEqualTo(policy.version() + 1);
        assertThat(after.term()).isEqualTo(1);
        assertThat(after.endsOn()).isEqualTo(policy.endsOn());
        assertThat(after.price()).isEqualTo(policy.price());
        assertThat(history(issued)).contains("policy.renewal.prepared");
    }

    @Test
    void la_remise_revue_change_la_prime_proposee() {
        Issued issued = semiannual();
        Policy policy = issued.policy();
        SalePrice identical = repriced(issued, policy.inputs());

        PolicyRenewal renewal = issued.as(() -> renewals.prepare(AGENT, issued.id(), ANY,
                with("remise", JSON.numberNode(-10))));

        assertThat(renewal.inputs()).containsEntry("remise", JSON.numberNode(-10));
        assertThat(renewal.changes()).containsExactly(
                new EndorsementChanges.Change("remise", JSON.numberNode(0), JSON.numberNode(-10)));
        assertThat(renewal.total()).isLessThan(identical.invoice().total());
        assertThat(term(issued, 2)).extracting(Invoice::total).usingElementComparator(BigDecimal::compareTo)
                .containsExactlyElementsOf(renewal.price().schedule().stream()
                        .map(SalePrice.SaleInstalment::amount).toList());
    }

    @Test
    void une_reponse_contractuelle_ne_change_pas_au_renouvellement() {
        Issued issued = declared(false);
        Policy policy = issued.policy();

        BusinessException refused = refusal(issued, () -> renewals.prepare(AGENT, issued.id(), ANY,
                with("puissanceFiscale", JSON.numberNode(9))));

        assertThat(refused.code()).isEqualTo(ErrorCode.VALIDATION_FAILED);
        assertThat(refused.violations()).extracting(FieldViolation::pointer, FieldViolation::code)
                .containsExactly(tuple("/answers/puissanceFiscale", "NOT_ALLOWED"));
        assertThat(issued.as(() -> renewals.current(AGENT, issued.id()))).isEmpty();
        assertThat(reread(issued).version()).isEqualTo(policy.version());
        RenewalSimulation usage = issued.as(() -> renewals.simulate(AGENT, issued.id(),
                with("usage", JSON.stringNode("PROFESSIONNEL"))));
        assertThat(usage.changes()).extracting(EndorsementChanges.Change::question).containsExactly("usage");
    }

    @Test
    void preparer_de_nouveau_remplace_la_proposition() {
        Issued issued = semiannual();
        PolicyRenewal first = issued.as(() -> renewals.prepare(AGENT, issued.id(), ANY, same()));

        PolicyRenewal second = issued.as(() -> renewals.prepare(AGENT, issued.id(), ANY,
                with("remise", JSON.numberNode(-5))));

        assertThat(second.id()).isNotEqualTo(first.id());
        assertThat(issued.as(() -> renewals.current(AGENT, issued.id()))).contains(second);
        PolicyRenewal withdrawn = issued.as(() -> repository.find(first.id())).orElseThrow();
        assertThat(withdrawn.state()).isEqualTo(RenewalState.WITHDRAWN);
        assertThat(withdrawn.decidedBy()).isEqualTo(AGENT.username());
        List<Invoice> next = term(issued, 2);
        assertThat(next).hasSize(4);
        assertThat(next).filteredOn(invoice -> invoice.status() == InvoiceStatus.CANCELLED).hasSize(2)
                .allSatisfy(invoice -> assertThat(invoice.cancelReason()).contains("revue"));
        assertThat(next).filteredOn(invoice -> invoice.status() == InvoiceStatus.ISSUED)
                .extracting(Invoice::total).usingElementComparator(BigDecimal::compareTo)
                .containsExactlyElementsOf(second.price().schedule().stream()
                        .map(SalePrice.SaleInstalment::amount).toList());
        assertThat(history(issued)).contains("policy.renewal.withdrawn");
    }

    @Test
    void une_version_retiree_se_renouvelle_sur_la_version_en_vente() {
        Issued issued = declared(false);
        UUID tenant = issued.fixtures().tenant;
        PublishedProducts.version(tenant, "0.2", "PUBLISHED", "2027-10-01 08:00:00+00",
                BillingFixtures.questionnaireDefinition(false));
        PublishedProducts.setStatus(tenant, "RETIRED");

        RenewalSimulation simulation = issued.as(() -> renewals.simulate(AGENT, issued.id(), same()));
        PolicyRenewal renewal = issued.as(() -> renewals.prepare(AGENT, issued.id(), ANY, same()));

        assertThat(simulation.versionBefore()).isEqualTo(issued.policy().versionNumber());
        assertThat(simulation.versionAfter()).isEqualTo("0.2");
        assertThat(simulation.offer().versionNumber()).isEqualTo("0.2");
        assertThat(renewal.versionNumber()).isEqualTo("0.2");
        assertThat(renewal.answers()).isEqualTo(issued.policy().answers());
    }

    @Test
    void une_regle_d_exclusion_refuse_le_renouvellement() {
        Issued issued = declared(true);
        UUID tenant = issued.fixtures().tenant;
        ObjectNode stricter = BillingFixtures.questionnaireDefinition(true);
        for (JsonNode rule : (ArrayNode) stricter.get("pricing").get("rules")) {
            if ("PUISSANCE_HORS_CIBLE".equals(rule.get("code").asString())) {
                ((ObjectNode) rule).put("condition", "puissanceFiscale > 5.0");
            }
        }
        PublishedProducts.version(tenant, "0.2", "PUBLISHED", "2027-10-01 08:00:00+00", stricter);
        PublishedProducts.setStatus(tenant, "RETIRED");

        BusinessException refused = refusal(issued, () -> renewals.prepare(AGENT, issued.id(), ANY, same()));

        assertThat(refused.code()).isEqualTo(ErrorCode.UNDERWRITING_RULE);
        assertThat(refused.getMessage()).contains("40 CV");
        assertThat(issued.as(() -> renewals.current(AGENT, issued.id()))).isEmpty();
        assertThat(term(issued, 2)).isEmpty();
    }

    @Test
    void hors_de_la_fenetre_le_renouvellement_est_refuse() {
        Issued issued = issued(BillingFixtures.withInstalments(quotes, box, "ANNUEL"),
                LocalDate.now(ZoneOffset.UTC).plusDays(60));
        Policy policy = issued.policy();

        BusinessException refused = refusal(issued, () -> renewals.prepare(AGENT, issued.id(), ANY, same()));

        assertThat(refused.code()).isEqualTo(ErrorCode.INVALID_STATE_TRANSITION);
        assertThat(refused.getMessage()).contains(RenewalTerms.window(policy.endsOn(), 400).opensOn()
                .format(java.time.format.DateTimeFormatter.ofPattern("dd/MM/yyyy")));
        assertThat(refusal(issued, () -> renewals.simulate(AGENT, issued.id(), same())).code())
                .isEqualTo(ErrorCode.INVALID_STATE_TRANSITION);
        assertThat(issued.as(() -> lifecycle.allowedActions(AGENT, policy)))
                .doesNotContain("preparePolicyRenewal").contains("declinePolicyRenewal");
    }

    @Test
    void un_avenant_retire_la_proposition_ouverte() {
        Issued issued = declared(false);
        PolicyRenewal proposed = issued.as(() -> renewals.prepare(AGENT, issued.id(), ANY, same()));

        issued.as(() -> lifecycle.endorse(AGENT, issued.id(), ANY, new EndorsementInput(issued.start().plusDays(30),
                EndorsementReason.RISK_CHANGE, null, null, Map.of("puissanceFiscale", JSON.numberNode(9)), null)));

        assertThat(issued.as(() -> repository.find(proposed.id())).orElseThrow().state())
                .isEqualTo(RenewalState.WITHDRAWN);
        assertThat(issued.as(() -> repository.open(issued.id()))).isEmpty();
        assertThat(term(issued, 2)).extracting(Invoice::status).containsOnly(InvoiceStatus.CANCELLED);
        assertThat(history(issued)).contains("policy.renewal.withdrawn");
        PolicyRenewal again = issued.as(() -> renewals.prepare(AGENT, issued.id(), ANY, same()));
        assertThat(again.answers()).containsEntry("puissanceFiscale", JSON.numberNode(9));
    }

    @Test
    void resilier_retire_la_proposition_sans_compter_ses_echeances() {
        Issued issued = semiannual();
        LocalDate effect = issued.start().plusDays(30);
        CancellationSimulation without = issued.as(() -> lifecycle.simulateCancellation(AGENT, issued.id(), effect,
                CancellationReason.VEHICLE_SOLD));
        issued.as(() -> renewals.prepare(AGENT, issued.id(), ANY, same()));

        CancellationSimulation with = issued.as(() -> lifecycle.simulateCancellation(AGENT, issued.id(), effect,
                CancellationReason.VEHICLE_SOLD));
        issued.as(() -> lifecycle.cancel(AGENT, issued.id(), ANY, effect, CancellationReason.VEHICLE_SOLD, null));

        assertThat(with.cancelledInvoices()).isEqualTo(without.cancelledInvoices());
        assertThat(with.refundDue()).isEqualTo(without.refundDue());
        assertThat(issued.as(() -> repository.open(issued.id()))).isEmpty();
        assertThat(term(issued, 2)).extracting(Invoice::status).containsOnly(InvoiceStatus.CANCELLED);
        assertThat(issued.as(() -> lifecycle.allowedActions(AGENT, reread(issued))))
                .doesNotContain("preparePolicyRenewal", "declinePolicyRenewal");
    }

    @Test
    void ne_pas_renouveler_trace_le_refus_et_annule_la_proposition() {
        Issued issued = semiannual();
        Policy policy = issued.policy();
        PolicyRenewal proposed = issued.as(() -> renewals.prepare(AGENT, issued.id(), ANY, same()));

        Policy declined = issued.as(() -> renewals.decline(AGENT, issued.id(), ANY,
                new NonRenewalInput(NonRenewalReason.INSURED_REQUEST, "Le client vend le véhicule.")));

        PolicyTransaction transaction = issued.as(() -> ledger.transactions(issued.id())).getLast();
        assertThat(transaction.type()).isEqualTo(PolicyTransactionType.NON_RENEWAL);
        assertThat(transaction.effectiveOn()).isEqualTo(issued.next());
        assertThat(transaction.endsOn()).isEqualTo(policy.endsOn());
        assertThat(transaction.reason()).isEqualTo("INSURED_REQUEST");
        assertThat(transaction.note()).isEqualTo("Le client vend le véhicule.");
        assertThat(text(issued, transaction.documentId())).contains("n'est pas renouvelé");
        PolicyRenewal closed = issued.as(() -> repository.find(proposed.id())).orElseThrow();
        assertThat(closed.state()).isEqualTo(RenewalState.DECLINED);
        assertThat(closed.transactionId()).isEqualTo(transaction.id());
        assertThat(term(issued, 2)).extracting(Invoice::status).containsOnly(InvoiceStatus.CANCELLED);
        assertThat(declined.endsOn()).isEqualTo(policy.endsOn());
        assertThat(declined.version()).isEqualTo(policy.version() + 2);
        assertThat(issued.as(() -> renewals.current(AGENT, issued.id()))).map(PolicyRenewal::state)
                .contains(RenewalState.DECLINED);
        assertThat(issued.as(() -> lifecycle.allowedActions(AGENT, declined)))
                .doesNotContain("preparePolicyRenewal", "declinePolicyRenewal");
        assertThat(history(issued)).contains("policy.renewal.declined");
    }

    @Test
    void preparer_apres_un_refus_est_refuse() {
        Issued issued = semiannual();
        issued.as(() -> renewals.decline(AGENT, issued.id(), ANY,
                new NonRenewalInput(NonRenewalReason.INSURED_REQUEST, null)));

        BusinessException refused = refusal(issued, () -> renewals.prepare(AGENT, issued.id(), ANY, same()));

        assertThat(refused.code()).isEqualTo(ErrorCode.INVALID_STATE_TRANSITION);
        assertThat(refusal(issued, () -> renewals.decline(AGENT, issued.id(), ANY,
                new NonRenewalInput(NonRenewalReason.INSURED_REQUEST, null))).code())
                .isEqualTo(ErrorCode.INVALID_STATE_TRANSITION);
        assertThat(term(issued, 2)).isEmpty();
    }

    @Test
    void la_decision_de_l_assureur_demande_le_pouvoir_de_resilier() {
        Issued issued = semiannual();
        NonRenewalInput insurer = new NonRenewalInput(NonRenewalReason.INSURER_DECISION, null);

        BusinessException refused = refusal(issued, () -> renewals.decline(AGENT, issued.id(), ANY, insurer));

        assertThat(refused.code()).isEqualTo(ErrorCode.DELEGATION_EXCEEDED);
        assertThat(issued.as(() -> ledger.transactions(issued.id()))).hasSize(1);
        delegate(issued.fixtures().tenant, "agent", true);
        issued.as(() -> renewals.decline(AGENT, issued.id(), ANY, insurer));
        assertThat(issued.as(() -> ledger.transactions(issued.id())).getLast().reason())
                .isEqualTo("INSURER_DECISION");
    }

    @Test
    void le_courtier_ne_renouvelle_pas() {
        Issued issued = semiannual();

        assertThat(refusal(issued, () -> renewals.simulate(BROKER, issued.id(), same())).code())
                .isEqualTo(ErrorCode.ACCESS_DENIED);
        assertThat(refusal(issued, () -> renewals.prepare(BROKER, issued.id(), ANY, same())).code())
                .isEqualTo(ErrorCode.ACCESS_DENIED);
        assertThat(refusal(issued, () -> renewals.decline(BROKER, issued.id(), ANY,
                new NonRenewalInput(NonRenewalReason.INSURED_REQUEST, null))).code())
                .isEqualTo(ErrorCode.ACCESS_DENIED);
        assertThat(issued.as(() -> lifecycle.allowedActions(BROKER, issued.policy())))
                .doesNotContain("preparePolicyRenewal", "declinePolicyRenewal");
        assertThat(issued.as(() -> lifecycle.allowedActions(ADMIN, issued.policy())))
                .contains("preparePolicyRenewal", "declinePolicyRenewal");
    }

    @Test
    void if_match_perime_refuse_412() {
        Issued issued = semiannual();
        LongConsumer stale = version -> {
            throw new BusinessException(ErrorCode.PRECONDITION_FAILED,
                    com.skyrocket.kernel.error.LocalizedMessage.of("Version périmée.", "Stale version."));
        };

        assertThat(refusal(issued, () -> renewals.prepare(AGENT, issued.id(), stale, same())).code())
                .isEqualTo(ErrorCode.PRECONDITION_FAILED);
        assertThat(refusal(issued, () -> renewals.decline(AGENT, issued.id(), stale,
                new NonRenewalInput(NonRenewalReason.INSURED_REQUEST, null))).code())
                .isEqualTo(ErrorCode.PRECONDITION_FAILED);
        assertThat(issued.as(() -> renewals.current(AGENT, issued.id()))).isEmpty();
    }
}
