package com.skyrocket.core.policy;

import static com.skyrocket.core.billing.BillingFixtures.ADMIN;
import static com.skyrocket.core.billing.BillingFixtures.AGENT;
import static com.skyrocket.core.billing.BillingFixtures.ANY;
import static com.skyrocket.core.billing.BillingFixtures.BROKER;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.assertj.core.api.Assertions.tuple;

import com.skyrocket.core.attestation.Attestation;
import com.skyrocket.core.attestation.Attestations;
import com.skyrocket.core.audit.AuditEntry;
import com.skyrocket.core.billing.BillingFixtures;
import com.skyrocket.core.billing.CashDesk;
import com.skyrocket.core.billing.Invoice;
import com.skyrocket.core.billing.InvoiceKind;
import com.skyrocket.core.billing.InvoiceStatus;
import com.skyrocket.core.billing.Invoices;
import com.skyrocket.core.billing.PaymentInput;
import com.skyrocket.core.billing.PaymentService;
import com.skyrocket.core.billing.RefundReason;
import com.skyrocket.core.document.StoredDocument;
import com.skyrocket.core.messaging.internal.MemoryMessageBox;
import com.skyrocket.core.product.SalePrice.PackRef;
import com.skyrocket.core.quote.Quote;
import com.skyrocket.core.quote.QuoteService;
import com.skyrocket.core.referential.JurisdictionPack;
import com.skyrocket.core.referential.JurisdictionPacks;
import com.skyrocket.core.support.IntegrationTest;
import com.skyrocket.kernel.error.BusinessException;
import com.skyrocket.kernel.error.ErrorCode;
import com.skyrocket.kernel.error.FieldViolation;
import com.skyrocket.kernel.error.LocalizedMessage;
import com.skyrocket.kernel.money.RoundingRule;
import com.skyrocket.core.billing.PaymentRequest;
import com.skyrocket.core.billing.PaymentStatus;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.math.BigDecimal;
import java.text.DecimalFormat;
import java.text.DecimalFormatSymbols;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.LongConsumer;
import java.util.function.Supplier;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.JsonNodeFactory;

/**
 * Avenant tarifé (§5.6) : la simulation ne change rien ; la confirmation re-tarifie le risque, émet la prime
 * complémentaire ou la ristourne au prorata, l'avenant PDF et, si l'immatriculation change, une nouvelle attestation.
 */
class PolicyEndorsementTest extends IntegrationTest {

    private static final JsonNodeFactory JSON = JsonNodeFactory.instance;

    @Autowired
    PolicyLifecycle lifecycle;

    @Autowired
    PolicyService policies;

    @Autowired
    PolicyLedger ledger;

    @Autowired
    Attestations attestations;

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

    private record Issued(BillingFixtures fixtures, Policy policy) {

        <T> T as(Supplier<T> work) {
            return fixtures.as(work);
        }

        LocalDate start() {
            return policy.startsAt().atZone(ZoneOffset.UTC).toLocalDate();
        }
    }

    /** Contrat annuel émis par questionnaire (immatriculation RC-1234-A), payé en espèces, effet dans dix jours. */
    private Issued issued(boolean rules) {
        BillingFixtures fixtures = BillingFixtures.withQuestionnaire(quotes, box, "RC-1234-A", rules);
        Quote ready = fixtures.ready(LocalDate.now(ZoneOffset.UTC).plusDays(10));
        fixtures.as(() -> desk.current(AGENT).orElseGet(() -> desk.open(AGENT, BigDecimal.ZERO)));
        fixtures.as(() -> payments.request(AGENT, ready.id(),
                new PaymentInput("CASH", null, null, null, "Mamadou Diallo")));
        return new Issued(fixtures, fixtures.as(() -> policies.bind(AGENT, ready.id(), ANY)));
    }

    private Issued issued() {
        return issued(false);
    }

    private static EndorsementInput change(LocalDate effect, EndorsementReason reason, String question,
            JsonNode answer) {
        return new EndorsementInput(effect, reason, null, null, Map.of(question, answer), null);
    }

    private static EndorsementInput morePower(LocalDate effect) {
        return change(effect, EndorsementReason.RISK_CHANGE, "puissanceFiscale", JSON.numberNode(9));
    }

    private static BusinessException refusal(Issued issued, Supplier<?> action) {
        Throwable thrown = catchThrowable(() -> issued.as(action));
        assertThat(thrown).isInstanceOf(BusinessException.class);
        return (BusinessException) thrown;
    }

    private RoundingRule rounding(Policy policy) {
        PackRef pack = policy.price().pack();
        return pack == null ? null : packs.all().stream()
                .filter(candidate -> candidate.jurisdiction().equals(pack.jurisdiction())
                        && candidate.version().equals(pack.version()))
                .map(JurisdictionPack::invoiceRounding)
                .findFirst().orElse(null);
    }

    private EndorsementPremium.Lines expected(Issued issued, Policy after, LocalDate effect) {
        Policy before = issued.policy();
        return EndorsementPremium.prorata(before.price().invoice(), after.price().invoice(), issued.start(),
                before.endsOn(), effect, rounding(before));
    }

    private List<Invoice> invoicesOf(Issued issued) {
        return issued.as(() -> policies.invoices(AGENT, issued.policy().id()));
    }

    private static Instant midnight(LocalDate day) {
        return day.atStartOfDay(ZoneOffset.UTC).toInstant();
    }

    private String text(Issued issued, java.util.UUID documentId) {
        PolicyDocument read = issued.as(() -> policies.document(AGENT, issued.policy().id(), documentId));
        try (PDDocument pdf = Loader.loadPDF(read.content())) {
            return new PDFTextStripper().getText(pdf).replace('\u00A0', ' ');
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static String money(BigDecimal amount) {
        DecimalFormatSymbols symbols = new DecimalFormatSymbols(Locale.ROOT);
        symbols.setGroupingSeparator(' ');
        return new DecimalFormat("#,##0.##", symbols).format(amount) + " GNF";
    }

    @Test
    void la_simulation_ne_change_rien() {
        Issued issued = issued();
        Policy policy = issued.policy();
        LocalDate effect = issued.start().plusDays(30);
        List<Invoice> before = invoicesOf(issued);

        EndorsementSimulation simulation = issued.as(() -> lifecycle.simulateEndorsement(AGENT, policy.id(),
                morePower(effect)));

        assertThat(simulation.effectiveOn()).isEqualTo(effect);
        assertThat(simulation.reason()).isEqualTo(EndorsementReason.RISK_CHANGE);
        assertThat(simulation.changes()).extracting(EndorsementChanges.Change::question)
                .containsExactly("puissanceFiscale");
        assertThat(simulation.priceBefore()).isEqualTo(policy.price());
        assertThat(simulation.priceAfter().invoice().total()).isGreaterThan(policy.price().invoice().total());
        assertThat(simulation.premium().total().signum()).isPositive();
        assertThat(simulation.warnings()).isEmpty();
        assertThat(simulation.newAttestation()).isFalse();
        Policy reread = issued.as(() -> policies.find(AGENT, policy.id()));
        assertThat(reread.version()).isEqualTo(policy.version());
        assertThat(reread.price()).isEqualTo(policy.price());
        assertThat(issued.as(() -> ledger.transactions(policy.id()))).hasSize(1);
        assertThat(invoicesOf(issued)).isEqualTo(before);
    }

    @Test
    void changer_la_puissance_emet_une_prime_complementaire_au_prorata() {
        Issued issued = issued();
        Policy policy = issued.policy();
        LocalDate effect = issued.start().plusDays(91);

        Policy endorsed = issued.as(() -> lifecycle.endorse(AGENT, policy.id(), ANY, morePower(effect)));

        EndorsementPremium.Lines expected = expected(issued, endorsed, effect);
        assertThat(expected.total().signum()).isPositive();
        assertThat(endorsed.answers().get("puissanceFiscale")).isEqualTo(JSON.numberNode(9));
        assertThat(endorsed.inputs().get("puissanceFiscale")).isEqualTo(JSON.numberNode(9));
        assertThat(endorsed.price().invoice().total()).isGreaterThan(policy.price().invoice().total());
        assertThat(endorsed.total()).isEqualByComparingTo(endorsed.price().invoice().total());
        assertThat(endorsed.version()).isEqualTo(policy.version() + 1);
        assertThat(invoicesOf(issued)).filteredOn(invoice -> invoice.endorsement() != null).singleElement()
                .satisfies(invoice -> {
                    assertThat(invoice.kind()).isEqualTo(InvoiceKind.PREMIUM);
                    assertThat(invoice.status()).isEqualTo(InvoiceStatus.ISSUED);
                    assertThat(invoice.endorsement()).isEqualTo(2);
                    assertThat(invoice.dueDate()).isEqualTo(effect);
                    assertThat(invoice.netPremium()).isEqualByComparingTo(expected.netPremium());
                    assertThat(invoice.policyFee()).isEqualByComparingTo(BigDecimal.ZERO);
                    assertThat(invoice.taxes()).isEqualByComparingTo(expected.taxes());
                    assertThat(invoice.rounding()).isEqualByComparingTo(expected.rounding());
                    assertThat(invoice.total()).isEqualByComparingTo(expected.total());
                });
        PolicyEndorsement endorsement = issued.as(() -> ledger.endorsements(policy.id())).getFirst();
        assertThat(endorsement.premium()).isEqualTo(expected);
        assertThat(endorsement.invoiceId()).isNotNull();
        assertThat(endorsement.priceBefore()).isEqualTo(policy.price());
        assertThat(endorsement.priceAfter()).isEqualTo(endorsed.price());
    }

    @Test
    void une_zone_moins_chere_emet_une_ristourne_remboursable() {
        Issued issued = issued();
        Policy policy = issued.policy();
        LocalDate effect = issued.start().plusDays(60);

        Policy endorsed = issued.as(() -> lifecycle.endorse(ADMIN, policy.id(), ANY,
                change(effect, EndorsementReason.RISK_CHANGE, "zone", JSON.stringNode("INTERIEUR"))));

        EndorsementPremium.Lines expected = expected(issued, endorsed, effect);
        assertThat(expected.total().signum()).isNegative();
        Invoice refund = invoicesOf(issued).stream().filter(invoice -> invoice.kind() == InvoiceKind.REFUND)
                .findFirst().orElseThrow();
        assertThat(refund.refundOf()).isEqualTo(RefundReason.ENDORSEMENT);
        assertThat(refund.endorsement()).isEqualTo(2);
        assertThat(refund.netPremium()).isEqualByComparingTo(expected.netPremium().negate());
        assertThat(refund.taxes()).isEqualByComparingTo(expected.taxes().negate());
        assertThat(refund.total()).isEqualByComparingTo(expected.total().negate());
        assertThat(invoicesOf(issued)).filteredOn(invoice -> invoice.kind() == InvoiceKind.PREMIUM)
                .noneMatch(invoice -> invoice.total().signum() < 0);

        Invoice refunded = issued.as(() -> invoices.recordRefund(ADMIN, refund.id(), ANY, "BANK_TRANSFER",
                "VIR-AVENANT-2", null, Instant.now()));

        assertThat(refunded.status()).isEqualTo(InvoiceStatus.REFUNDED);
    }

    @Test
    void une_nouvelle_immatriculation_delivre_une_nouvelle_attestation() {
        Issued issued = issued();
        Policy policy = issued.policy();
        LocalDate effect = issued.start().plusDays(30);
        Attestation first = issued.as(() -> attestations.forPolicy(AGENT, policy.id())).orElseThrow();
        assertThat(first.plate()).isEqualTo("RC-1234-A");

        EndorsementSimulation simulation = issued.as(() -> lifecycle.simulateEndorsement(AGENT, policy.id(),
                change(effect, EndorsementReason.VEHICLE_CHANGE, "immatriculation", JSON.stringNode("RC-9876-B"))));
        Policy endorsed = issued.as(() -> lifecycle.endorse(AGENT, policy.id(), ANY,
                change(effect, EndorsementReason.VEHICLE_CHANGE, "immatriculation", JSON.stringNode("RC-9876-B"))));

        assertThat(simulation.newAttestation()).isTrue();
        assertThat(simulation.premium().total()).isEqualByComparingTo(BigDecimal.ZERO);
        assertThat(endorsed.answers().get("immatriculation")).isEqualTo(JSON.stringNode("RC-9876-B"));
        assertThat(endorsed.price()).isEqualTo(policy.price());
        assertThat(invoicesOf(issued)).noneMatch(invoice -> invoice.endorsement() != null);
        Attestation former = issued.as(() -> attestations.find(AGENT, first.id()));
        assertThat(former.revokedAt()).isEqualTo(midnight(effect));
        Attestation renewed = issued.as(() -> attestations.forPolicy(AGENT, policy.id())).orElseThrow();
        assertThat(renewed.id()).isNotEqualTo(first.id());
        assertThat(renewed.plate()).isEqualTo("RC-9876-B");
        assertThat(renewed.startsAt()).isEqualTo(midnight(effect));
        assertThat(renewed.endsOn()).isEqualTo(policy.endsOn());
        assertThat(renewed.revokedAt()).isNull();
    }

    @Test
    void une_regle_d_exclusion_refuse_l_avenant() {
        Issued issued = issued(true);
        Policy policy = issued.policy();

        BusinessException refused = refusal(issued, () -> lifecycle.endorse(AGENT, policy.id(), ANY,
                change(issued.start().plusDays(30), EndorsementReason.RISK_CHANGE, "puissanceFiscale",
                        JSON.numberNode(45))));

        assertThat(refused.code()).isEqualTo(ErrorCode.UNDERWRITING_RULE);
        assertThat(refused.getMessage()).contains("40 CV");
        assertThat(issued.as(() -> ledger.transactions(policy.id()))).hasSize(1);
        assertThat(issued.as(() -> policies.find(AGENT, policy.id())).version()).isEqualTo(policy.version());
    }

    @Test
    void une_question_non_contractuelle_ne_change_pas() {
        Issued issued = issued();
        Policy policy = issued.policy();

        BusinessException refused = refusal(issued, () -> lifecycle.simulateEndorsement(AGENT, policy.id(),
                change(issued.start().plusDays(30), EndorsementReason.RISK_CHANGE, "usage",
                        JSON.stringNode("PROFESSIONNEL"))));

        assertThat(refused.code()).isEqualTo(ErrorCode.VALIDATION_FAILED);
        assertThat(refused.violations()).extracting(FieldViolation::pointer, FieldViolation::code)
                .containsExactly(tuple("/answers/usage", "NOT_ALLOWED"));
    }

    @Test
    void un_contrat_suspendu_ne_se_modifie_pas() {
        Issued issued = issued();
        Policy policy = issued.policy();
        issued.as(() -> lifecycle.suspend(AGENT, policy.id(), ANY, issued.start().plusDays(10),
                SuspensionReason.VEHICLE_IMMOBILISED, null));

        BusinessException refused = refusal(issued, () -> lifecycle.endorse(AGENT, policy.id(), ANY,
                morePower(issued.start().plusDays(30))));

        assertThat(refused.code()).isEqualTo(ErrorCode.INVALID_STATE_TRANSITION);
        assertThat(issued.as(() -> ledger.transactions(policy.id()))).hasSize(2);
    }

    @Test
    void if_match_perime_refuse_412() {
        Issued issued = issued();
        Policy policy = issued.policy();
        LongConsumer stale = version -> {
            if (version != policy.version()) {
                throw new BusinessException(ErrorCode.PRECONDITION_FAILED,
                        LocalizedMessage.of("Version périmée.", "Stale version."));
            }
        };
        issued.as(() -> lifecycle.endorse(AGENT, policy.id(), ANY, morePower(issued.start().plusDays(20))));

        assertThat(refusal(issued, () -> lifecycle.endorse(AGENT, policy.id(), stale,
                change(issued.start().plusDays(30), EndorsementReason.RISK_CHANGE, "zone",
                        JSON.stringNode("INTERIEUR")))).code()).isEqualTo(ErrorCode.PRECONDITION_FAILED);
    }

    @Test
    void le_courtier_ne_modifie_pas() {
        Issued issued = issued();
        Policy policy = issued.policy();

        assertThat(refusal(issued, () -> lifecycle.endorse(BROKER, policy.id(), ANY,
                morePower(issued.start().plusDays(30)))).code()).isEqualTo(ErrorCode.ACCESS_DENIED);
        assertThat(refusal(issued, () -> lifecycle.simulateEndorsement(BROKER, policy.id(),
                morePower(issued.start().plusDays(30)))).code()).isEqualTo(ErrorCode.ACCESS_DENIED);
        assertThat(issued.as(() -> lifecycle.allowedActions(BROKER, policy))).doesNotContain("endorsePolicy");
    }

    @Test
    void resilier_avant_le_dernier_avenant_est_refuse() {
        Issued issued = issued();
        Policy policy = issued.policy();
        issued.as(() -> lifecycle.endorse(AGENT, policy.id(), ANY, morePower(issued.start().plusDays(60))));

        BusinessException cancel = refusal(issued, () -> lifecycle.cancel(AGENT, policy.id(), ANY,
                issued.start().plusDays(30), CancellationReason.VEHICLE_SOLD, null));
        BusinessException suspend = refusal(issued, () -> lifecycle.suspend(AGENT, policy.id(), ANY,
                issued.start().plusDays(30), SuspensionReason.VEHICLE_IMMOBILISED, null));
        BusinessException endorse = refusal(issued, () -> lifecycle.endorse(AGENT, policy.id(), ANY,
                change(issued.start().plusDays(59), EndorsementReason.RISK_CHANGE, "zone",
                        JSON.stringNode("INTERIEUR"))));

        assertThat(List.of(cancel, suspend, endorse)).extracting(BusinessException::code)
                .containsOnly(ErrorCode.INVALID_STATE_TRANSITION);
        assertThat(issued.as(() -> ledger.transactions(policy.id()))).hasSize(2);
        assertThat(issued.as(() -> lifecycle.cancel(AGENT, policy.id(), ANY, issued.start().plusDays(60),
                CancellationReason.VEHICLE_SOLD, null))).isNotNull();
    }

    @Test
    void la_ristourne_de_resiliation_suit_le_nouveau_prix() {
        Issued issued = issued();
        Policy policy = issued.policy();
        Policy endorsed = issued.as(() -> lifecycle.endorse(AGENT, policy.id(), ANY,
                morePower(issued.start().plusDays(30))));
        LocalDate effect = issued.start().plusDays(100);

        CancellationSimulation simulation = issued.as(() -> lifecycle.simulateCancellation(AGENT, policy.id(),
                effect, CancellationReason.VEHICLE_SOLD));

        Refund afterEndorsement = Refund.cancellation(endorsed.price().netPremium(), policy.currency(),
                issued.start(), policy.endsOn(), effect, CancellationReason.VEHICLE_SOLD);
        Refund original = Refund.cancellation(policy.price().netPremium(), policy.currency(), issued.start(),
                policy.endsOn(), effect, CancellationReason.VEHICLE_SOLD);
        assertThat(simulation.refund().amount()).isEqualByComparingTo(afterEndorsement.amount());
        assertThat(simulation.refund().amount()).isGreaterThan(original.amount());
    }

    @Test
    void l_avenant_et_son_pdf_s_inscrivent_a_l_historique() {
        Issued issued = issued();
        Policy policy = issued.policy();
        LocalDate effect = issued.start().plusDays(30);
        assertThat(issued.as(() -> lifecycle.allowedActions(AGENT, policy))).contains("endorsePolicy");

        issued.as(() -> lifecycle.endorse(AGENT, policy.id(), ANY, new EndorsementInput(effect,
                EndorsementReason.PLAN_CHANGE, "TIERS_PLUS", List.of(), Map.of(), "Demande de l'assuré")));

        List<PolicyTransaction> transactions = issued.as(() -> ledger.transactions(policy.id()));
        assertThat(transactions).extracting(PolicyTransaction::sequence, PolicyTransaction::type).containsExactly(
                tuple(1, PolicyTransactionType.NEW_BUSINESS), tuple(2, PolicyTransactionType.ENDORSEMENT));
        PolicyTransaction endorsement = transactions.get(1);
        assertThat(endorsement.effectiveOn()).isEqualTo(effect);
        assertThat(endorsement.reason()).isEqualTo("PLAN_CHANGE");
        assertThat(endorsement.note()).isEqualTo("Demande de l'assuré");
        assertThat(endorsement.endsOn()).isEqualTo(policy.endsOn());
        assertThat(issued.as(() -> ledger.endorsement(endorsement.id()))).hasValueSatisfying(recorded -> {
            assertThat(recorded.planBefore()).isEqualTo("TIERS");
            assertThat(recorded.planAfter()).isEqualTo("TIERS_PLUS");
            assertThat(recorded.changes()).isEmpty();
        });
        List<StoredDocument> documents = issued.as(() -> policies.documents(AGENT, policy.id()));
        assertThat(documents).filteredOn(document -> document.id().equals(endorsement.documentId())).singleElement()
                .satisfies(document -> {
                    assertThat(document.kind()).isEqualTo(PolicyDocuments.ENDORSEMENT);
                    assertThat(document.fileName()).isEqualTo(policy.number() + "-avenant-2.pdf");
                });
        assertThat(issued.as(() -> ledger.currentSegments(policy.id()))).hasSize(1);
        assertThat(issued.as(() -> policies.history(AGENT, policy.id()))).extracting(AuditEntry::action)
                .contains("policy.endorsed");
        assertThat(issued.as(() -> policies.find(AGENT, policy.id())).plan()).isEqualTo("TIERS_PLUS");
    }

    @Test
    void l_avenant_pdf_detaille_la_declaration_et_la_prime() {
        Issued issued = issued();
        Policy policy = issued.policy();
        LocalDate effect = issued.start().plusDays(91);

        Policy endorsed = issued.as(() -> lifecycle.endorse(AGENT, policy.id(), ANY, morePower(effect)));

        EndorsementPremium.Lines expected = expected(issued, endorsed, effect);
        PolicyTransaction endorsement = issued.as(() -> ledger.transactions(policy.id())).getLast();
        assertThat(text(issued, endorsement.documentId()))
                .contains("Avenant")
                .contains(policy.number() + "-2")
                .contains("Modification du risque")
                .contains("Puissance fiscale")
                .contains("Prime annuelle TTC avant")
                .contains(money(policy.price().invoice().total()))
                .contains(money(endorsed.price().invoice().total()))
                .contains("Prime complémentaire")
                .contains(money(expected.total()));
    }

    @Test
    void payer_la_prime_complementaire_rend_sa_quittance() {
        Issued issued = issued();
        Policy policy = issued.policy();
        issued.as(() -> lifecycle.endorse(AGENT, policy.id(), ANY, morePower(issued.start().plusDays(30))));
        Invoice premium = invoicesOf(issued).stream().filter(invoice -> invoice.endorsement() != null)
                .findFirst().orElseThrow();

        PaymentRequest paid = issued.as(() -> payments.request(AGENT,
                new PaymentInput("CASH", null, null, null, "Mamadou Diallo").forInvoice(premium.id())));

        assertThat(paid.status()).isEqualTo(PaymentStatus.CONFIRMED);
        Invoice settled = issued.as(() -> invoices.find(premium.id()));
        assertThat(settled.status()).isEqualTo(InvoiceStatus.PAID);
        assertThat(text(issued, settled.documentId()))
                .contains("Prime complémentaire — avenant n°2")
                .contains(policy.number() + "-2")
                .contains(money(premium.total()));
    }
}
