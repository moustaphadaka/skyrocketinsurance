package com.skyrocket.core.policy;

import static com.skyrocket.core.billing.BillingFixtures.AGENT;
import static com.skyrocket.core.billing.BillingFixtures.ANY;
import static com.skyrocket.core.billing.BillingFixtures.BROKER;
import static org.assertj.core.api.Assertions.assertThat;

import com.skyrocket.core.billing.BillingFixtures;
import com.skyrocket.core.billing.CashDesk;
import com.skyrocket.core.billing.Invoice;
import com.skyrocket.core.billing.PaymentInput;
import com.skyrocket.core.document.StoredDocument;
import com.skyrocket.core.evidence.EvidenceFile;
import com.skyrocket.core.evidence.EvidenceFiles;
import com.skyrocket.core.evidence.EvidenceStep;
import com.skyrocket.core.messaging.internal.MemoryMessageBox;
import com.skyrocket.core.billing.PaymentService;
import com.skyrocket.core.quote.Quote;
import com.skyrocket.core.quote.QuoteService;
import com.skyrocket.core.support.IntegrationTest;
import com.skyrocket.core.support.OwnerDatabase;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.math.BigDecimal;
import java.text.DecimalFormat;
import java.text.DecimalFormatSymbols;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Locale;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** Conditions particulières et quittance du contrat émis (§5.6, §5.8), et leurs empreintes au dossier de preuve. */
class PolicyDocumentsTest extends IntegrationTest {

    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("dd/MM/yyyy");

    @Autowired
    PolicyService policies;

    @Autowired
    QuoteService quotes;

    @Autowired
    PaymentService payments;

    @Autowired
    CashDesk desk;

    @Autowired
    EvidenceFiles evidence;

    @Autowired
    MemoryMessageBox box;

    private record Issued(BillingFixtures fixtures, Quote quote, Policy policy) {}

    /** Devis prêt à émettre, payé en espèces, puis émis par l'agent ; client anglophone si demandé. */
    private Issued issued(boolean english) {
        BillingFixtures fixtures = BillingFixtures.withBank(quotes, box);
        Quote quote = fixtures.ready();
        if (english) {
            OwnerDatabase.execute(
                    "update party.party set preferred_language = 'en' where id = '" + fixtures.party + "'");
        }
        fixtures.as(() -> desk.current(AGENT).orElseGet(() -> desk.open(AGENT, BigDecimal.ZERO)));
        fixtures.as(() -> payments.request(AGENT, quote.id(),
                new PaymentInput("CASH", null, null, null, "Mamadou Diallo")));
        Policy policy = fixtures.as(() -> policies.bind(AGENT, quote.id(), ANY));
        return new Issued(fixtures, quote, policy);
    }

    private static StoredDocument kind(List<StoredDocument> documents, String kind) {
        return documents.stream().filter(document -> document.kind().equals(kind)).findFirst().orElseThrow();
    }

    private String text(Issued issued, StoredDocument document) {
        PolicyDocument read = issued.fixtures().as(
                () -> policies.document(BROKER, issued.policy().id(), document.id()));
        assertThat(read.document()).isEqualTo(document);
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
    void les_conditions_particulieres_reprennent_le_contrat() {
        Issued issued = issued(false);
        Policy policy = issued.policy();
        List<StoredDocument> documents = issued.fixtures().as(() -> policies.documents(AGENT, policy.id()));

        assertThat(documents).extracting(StoredDocument::kind).containsExactly("POLICY_SCHEDULE", "INVOICE",
                "ATTESTATION");
        StoredDocument schedule = kind(documents, "POLICY_SCHEDULE");
        assertThat(schedule.fileName()).isEqualTo(policy.number() + "-conditions-particulieres.pdf");
        assertThat(schedule.mediaType()).isEqualTo("application/pdf");
        assertThat(schedule.createdBy()).isEqualTo("agent");

        String text = text(issued, schedule);
        LocalDate start = policy.startsAt().atZone(ZoneOffset.UTC).toLocalDate();
        assertThat(text)
                .contains("Conditions particulières")
                .contains(policy.number())
                .contains(issued.quote().reference())
                .contains("Mamadou DIALLO")
                .contains("Auto Particulier Guinée")
                .contains("Tiers")
                .contains(DAY.format(start))
                .contains(DAY.format(policy.endsOn()))
                .contains("Responsabilité civile")
                .contains("Défense et recours")
                .contains("Prime TTC")
                .contains(money(policy.total()))
                .contains("Déclarations du souscripteur")
                .contains(issued.quote().declaration().answers().getFirst().label().fr());
    }

    @Test
    void la_quittance_detaille_la_prime_et_le_paiement() {
        Issued issued = issued(false);
        Policy policy = issued.policy();
        Invoice invoice = issued.fixtures().as(() -> policies.invoices(AGENT, policy.id())).getFirst();
        StoredDocument document = kind(issued.fixtures().as(() -> policies.documents(AGENT, policy.id())), "INVOICE");

        assertThat(document.fileName()).isEqualTo(invoice.number() + "-quittance.pdf");
        String text = text(issued, document);
        assertThat(invoice.paymentReference()).startsWith("PAI-");
        assertThat(text)
                .contains("Quittance")
                .contains(invoice.number())
                .contains(policy.number())
                .contains("Mamadou DIALLO")
                .contains("Prime nette")
                .contains(money(invoice.netPremium()))
                .contains("Accessoires")
                .contains("Taxes")
                .contains(money(invoice.taxes()))
                .contains("Arrondi")
                .contains("Total")
                .contains(money(invoice.total()))
                .contains("Payée")
                .contains(invoice.paymentReference())
                .contains("Espèces");
    }

    @Test
    void un_client_anglophone_recoit_ses_documents_en_anglais() {
        Issued issued = issued(true);
        Policy policy = issued.policy();
        List<StoredDocument> documents = issued.fixtures().as(() -> policies.documents(AGENT, policy.id()));

        StoredDocument schedule = kind(documents, "POLICY_SCHEDULE");
        assertThat(schedule.fileName()).isEqualTo(policy.number() + "-policy-schedule.pdf");
        assertThat(text(issued, schedule))
                .contains("Policy schedule")
                .contains("Private Car Guinea")
                .contains("Third party")
                .contains("Third-party liability")
                .contains("Total premium")
                .contains("Policyholder's declarations")
                .doesNotContain("Conditions particulières");
        StoredDocument invoice = kind(documents, "INVOICE");
        assertThat(invoice.fileName()).endsWith("-premium-receipt.pdf");
        assertThat(text(issued, invoice))
                .contains("Premium receipt")
                .contains("Net premium")
                .contains("Paid")
                .contains("Cash")
                .doesNotContain("Prime nette");
        StoredDocument attestation = kind(documents, "ATTESTATION");
        assertThat(attestation.fileName()).endsWith("-insurance-certificate.pdf");
        assertThat(text(issued, attestation))
                .contains("Certificate of insurance")
                .contains("Vehicle registration")
                .contains("Not provided")
                .contains("Private Car Guinea")
                .doesNotContain("Attestation d");
    }

    @Test
    void le_dossier_de_preuve_garde_trois_empreintes() {
        Issued issued = issued(false);
        Policy policy = issued.policy();
        List<StoredDocument> documents = issued.fixtures().as(() -> policies.documents(AGENT, policy.id()));

        EvidenceFile file = issued.fixtures().as(() -> evidence.file("QUOTE", issued.quote().id()));
        EvidenceStep last = file.steps().getLast();
        assertThat(last.step()).isEqualTo("POLICY_ISSUED");
        assertThat(last.actorName()).isEqualTo("agent");
        assertThat(last.details()).containsEntry("policy", policy.number());
        assertThat(last.documents()).extracting(document -> document.kind() + " " + document.sha256())
                .containsExactly(
                        "POLICY_SCHEDULE " + kind(documents, "POLICY_SCHEDULE").sha256(),
                        "INVOICE " + kind(documents, "INVOICE").sha256(),
                        "ATTESTATION " + kind(documents, "ATTESTATION").sha256());
        assertThat(last.details()).containsKey("attestation");
        assertThat(file.integrity().verified()).isTrue();
    }
}
