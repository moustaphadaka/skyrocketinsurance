package com.skyrocket.core.policy;

import static com.skyrocket.core.billing.BillingFixtures.AGENT;
import static com.skyrocket.core.billing.BillingFixtures.ANY;
import static org.assertj.core.api.Assertions.assertThat;

import com.skyrocket.core.billing.BillingFixtures;
import com.skyrocket.core.billing.CashDesk;
import com.skyrocket.core.billing.Invoice;
import com.skyrocket.core.billing.InvoiceReminder;
import com.skyrocket.core.billing.Invoices;
import com.skyrocket.core.billing.PaymentInput;
import com.skyrocket.core.billing.PaymentService;
import com.skyrocket.core.common.tenancy.TenantContext;
import com.skyrocket.core.messaging.MessageFormats;
import com.skyrocket.core.messaging.internal.MemoryMessageBox;
import com.skyrocket.core.quote.Quote;
import com.skyrocket.core.quote.QuoteFixtures;
import com.skyrocket.core.quote.QuoteService;
import com.skyrocket.core.support.IntegrationTest;
import com.skyrocket.core.support.OwnerDatabase;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * Avis d'échéance et relances (§5.8, §5.11) : une échéance émise et impayée est annoncée au client avant sa date, puis
 * relancée après ; le premier jour de retard ouvre la tâche d'appel de l'agent, que le lettrage ferme.
 */
class PremiumRemindersTest extends IntegrationTest {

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
    PolicyRenewals renewals;

    @Autowired
    PolicyReceivables receivables;

    @Autowired
    Invoices invoices;

    @Autowired
    MemoryMessageBox box;

    @Autowired
    JdbcClient jdbc;

    private record Issued(BillingFixtures fixtures, Policy policy) {

        <T> T as(Supplier<T> work) {
            return fixtures.as(work);
        }
    }

    /** Message enregistré : modèle, texte, client et objet. */
    private record Sent(String template, String text, UUID partyId, UUID subjectId) {}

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
        return issued.as(() -> policies.invoices(AGENT, issued.policy().id()));
    }

    /** Deuxième échéance du terme courant : émise, impayée. */
    private Invoice second(Issued issued) {
        return invoicesOf(issued).get(1);
    }

    private Optional<Integer> remind(Issued issued, Invoice invoice, LocalDate today) {
        return issued.as(() -> receivables.remind(invoice.id(), today));
    }

    private List<Integer> reminded(Issued issued, Invoice invoice) {
        return issued.as(() -> invoices.reminders(invoice.id())).stream().map(InvoiceReminder::offsetDays).toList();
    }

    private void pay(Issued issued, Invoice invoice) {
        issued.as(() -> payments.request(AGENT,
                new PaymentInput("CASH", null, null, null, "Mamadou Diallo").forInvoice(invoice.id())));
    }

    private List<Sent> sent(Issued issued, String template) {
        return TenantContext.callAs(issued.fixtures().tenant, () -> jdbc.sql("""
                        select template, text, party_id, subject_id from messaging.message
                        where template = :template order by created_at""")
                .param("template", template)
                .query((rs, n) -> new Sent(rs.getString("template"), rs.getString("text"),
                        rs.getObject("party_id", UUID.class), rs.getObject("subject_id", UUID.class)))
                .list());
    }

    private static String link(Issued issued) {
        return "/souscription/contrats/" + issued.policy().id();
    }

    @Test
    void l_avis_d_echeance_part_trente_jours_avant() {
        Issued issued = issued();
        Invoice second = second(issued);

        Optional<Integer> offset = remind(issued, second, second.dueDate().minusDays(30));

        assertThat(offset).contains(-30);
        assertThat(reminded(issued, second)).containsExactly(-30);
        assertThat(sent(issued, "PREMIUM_DUE_SOON")).singleElement().satisfies(message -> {
            assertThat(message.partyId()).isEqualTo(issued.fixtures().party);
            assertThat(message.subjectId()).isEqualTo(issued.policy().id());
            assertThat(message.text()).contains(issued.policy().number()).contains("2/4")
                    .contains(MessageFormats.amount(second.total(), "fr")).contains(second.currency())
                    .contains(MessageFormats.date(second.dueDate(), "fr")).contains(second.number());
        });
        assertThat(box.to(issued.fixtures().phone)).anySatisfy(stored -> assertThat(stored.text())
                .contains(second.number()));
        assertThat(QuoteFixtures.tasks(issued.fixtures().tenant)).noneMatch(task -> task.startsWith("PREMIUM"));
    }

    @Test
    void une_seconde_passe_ne_relance_pas() {
        Issued issued = issued();
        Invoice second = second(issued);
        remind(issued, second, second.dueDate().minusDays(30));

        assertThat(remind(issued, second, second.dueDate().minusDays(29))).isEmpty();
        assertThat(remind(issued, second, second.dueDate().minusDays(30))).isEmpty();
        assertThat(reminded(issued, second)).containsExactly(-30);
        assertThat(sent(issued, "PREMIUM_DUE_SOON")).hasSize(1);
    }

    @Test
    void j_plus_un_relance_et_ouvre_la_tache_d_appel() {
        Issued issued = issued();
        Invoice second = second(issued);

        assertThat(remind(issued, second, second.dueDate().plusDays(1))).contains(1);

        assertThat(reminded(issued, second)).containsExactly(1);
        assertThat(sent(issued, "PREMIUM_OVERDUE")).singleElement().satisfies(message -> assertThat(message.text())
                .contains(issued.policy().number()).contains("2/4").contains(second.number())
                .contains(MessageFormats.date(second.dueDate(), "fr")));
        assertThat(sent(issued, "PREMIUM_DUE_SOON")).isEmpty();
        assertThat(QuoteFixtures.tasks(issued.fixtures().tenant)).filteredOn(task -> task.startsWith("PREMIUM"))
                .containsExactly("PREMIUM_FOLLOW_UP OPEN - UNDERWRITER " + link(issued));
    }

    @Test
    void le_paiement_ferme_la_tache_d_appel() {
        Issued issued = issued();
        Invoice second = second(issued);
        remind(issued, second, second.dueDate().plusDays(1));

        pay(issued, second);

        assertThat(QuoteFixtures.tasks(issued.fixtures().tenant)).filteredOn(task -> task.startsWith("PREMIUM"))
                .containsExactly("PREMIUM_FOLLOW_UP COMPLETED PAID UNDERWRITER " + link(issued));
    }

    @Test
    void une_echeance_payee_n_est_pas_relancee() {
        Issued issued = issued();
        Invoice first = invoicesOf(issued).getFirst();
        Invoice second = second(issued);
        pay(issued, second);

        assertThat(remind(issued, first, first.dueDate().plusDays(1))).isEmpty();
        assertThat(remind(issued, second, second.dueDate().minusDays(30))).isEmpty();
        assertThat(remind(issued, second, second.dueDate().plusDays(1))).isEmpty();
        assertThat(reminded(issued, first)).isEmpty();
        assertThat(reminded(issued, second)).isEmpty();
    }

    @Test
    void un_contrat_resilie_n_est_pas_relance() {
        Issued issued = issued();
        Invoice second = second(issued);
        LocalDate effect = second.dueDate().plusDays(10);
        issued.as(() -> lifecycle.cancel(AGENT, issued.policy().id(), ANY, effect, CancellationReason.VEHICLE_SOLD,
                null));

        assertThat(remind(issued, second, effect)).isEmpty();
        assertThat(remind(issued, second, effect.plusDays(5))).isEmpty();
        assertThat(reminded(issued, second)).isEmpty();
        assertThat(sent(issued, "PREMIUM_OVERDUE")).isEmpty();
    }

    @Test
    void la_proposition_de_renouvellement_est_annoncee_mais_pas_relancee_apres_echeance() {
        Issued issued = issued();
        issued.as(() -> renewals.prepare(AGENT, issued.policy().id(), ANY, new RenewalInput(Map.of(), null)));
        Invoice proposed = invoicesOf(issued).stream()
                .filter(invoice -> invoice.term() == 2 && invoice.instalment() == 1)
                .findFirst().orElseThrow();
        assertThat(proposed.dueDate()).isEqualTo(issued.policy().endsOn().plusDays(1));

        assertThat(remind(issued, proposed, proposed.dueDate().minusDays(7))).contains(-7);
        assertThat(remind(issued, proposed, proposed.dueDate().plusDays(1))).isEmpty();

        assertThat(reminded(issued, proposed)).containsExactly(-7);
        assertThat(sent(issued, "PREMIUM_DUE_SOON")).singleElement()
                .satisfies(message -> assertThat(message.text()).contains("1/4").contains(proposed.number()));
        assertThat(sent(issued, "PREMIUM_OVERDUE")).isEmpty();
        assertThat(QuoteFixtures.tasks(issued.fixtures().tenant)).noneMatch(task -> task.startsWith("PREMIUM"));
    }

    @Test
    void un_client_sans_telephone_est_relance_sans_message() {
        Issued issued = issued();
        Invoice second = second(issued);
        OwnerDatabase.execute("delete from party.contact where party_id = '%s'".formatted(issued.fixtures().party));

        assertThat(remind(issued, second, second.dueDate().minusDays(7))).contains(-7);

        assertThat(reminded(issued, second)).containsExactly(-7);
        assertThat(sent(issued, "PREMIUM_DUE_SOON")).isEmpty();
    }
}
