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
import com.skyrocket.core.messaging.internal.MemoryMessageBox;
import com.skyrocket.core.quote.Quote;
import com.skyrocket.core.quote.QuoteService;
import com.skyrocket.core.support.IntegrationTest;
import com.skyrocket.core.support.OwnerDatabase;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import java.util.function.Supplier;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * Tâche quotidienne des impayés (§5.8) : locataire par locataire, échéance par échéance, chacune dans sa transaction,
 * la relance due puis l'étape due de la procédure ; un échec est compté sans arrêter la passe.
 */
class ReceivablesSweepTest extends IntegrationTest {

    @Autowired
    QuoteService quotes;

    @Autowired
    PaymentService payments;

    @Autowired
    CashDesk desk;

    @Autowired
    PolicyService policies;

    @Autowired
    ReceivablesSweep sweep;

    @Autowired
    DunningRepository dunnings;

    @Autowired
    Invoices invoices;

    @Autowired
    MemoryMessageBox box;

    @Autowired
    PolicyLifecycle lifecycle;

    private record Issued(BillingFixtures fixtures, Policy policy) {

        <T> T as(Supplier<T> work) {
            return fixtures.as(work);
        }

        UUID id() {
            return policy.id();
        }
    }

    private static LocalDate start() {
        return LocalDate.now(ZoneOffset.UTC).plusDays(10);
    }

    private Issued issued(BillingFixtures fixtures) {
        Quote ready = fixtures.ready(start());
        fixtures.as(() -> desk.current(AGENT).orElseGet(() -> desk.open(AGENT, BigDecimal.ZERO)));
        fixtures.as(() -> payments.request(AGENT, ready.id(),
                new PaymentInput("CASH", null, null, null, "Mamadou Diallo")));
        return new Issued(fixtures, fixtures.as(() -> policies.bind(AGENT, ready.id(), ANY)));
    }

    /** Contrat trimestriel émis, la première échéance payée, effet dans dix jours, dans un nouveau locataire. */
    private Issued quarterly() {
        return issued(BillingFixtures.withInstalments(quotes, box, "TRIMESTRIEL"));
    }

    private Invoice second(Issued issued) {
        return issued.as(() -> policies.invoices(AGENT, issued.id())).get(1);
    }

    private List<Integer> reminded(Issued issued, Invoice invoice) {
        return issued.as(() -> invoices.reminders(invoice.id())).stream().map(InvoiceReminder::offsetDays).toList();
    }

    @Test
    void la_passe_relance_puis_applique_la_procedure_sur_chaque_locataire() {
        Issued first = quarterly();
        Issued other = quarterly();
        assertThat(first.fixtures().tenant).isNotEqualTo(other.fixtures().tenant);
        Invoice due = second(first);
        LocalDate notice = due.dueDate().plusDays(10);

        ReceivablesSweep.Result result = sweep.sweep(notice);

        assertThat(result.reminded()).isGreaterThanOrEqualTo(2);
        assertThat(result.noticed()).isGreaterThanOrEqualTo(2);
        for (Issued issued : List.of(first, other)) {
            Invoice invoice = second(issued);
            assertThat(reminded(issued, invoice)).containsExactly(1);
            assertThat(issued.as(() -> dunnings.find(invoice.id()))).get()
                    .satisfies(dunning -> assertThat(dunning.noticeOn()).isEqualTo(notice));
        }

        ReceivablesSweep.Result again = sweep.sweep(first.fixtures().tenant, notice, null);

        assertThat(again).isEqualTo(new ReceivablesSweep.Result(0, 0, 0, 0, 0));
        ReceivablesSweep.Result suspension = sweep.sweep(first.fixtures().tenant, notice.plusDays(30), null);
        assertThat(suspension).isEqualTo(new ReceivablesSweep.Result(0, 0, 1, 0, 0));
    }

    @Test
    void une_remise_en_vigueur_manquee_au_paiement_est_reprise_par_la_passe() {
        Issued issued = quarterly();
        Invoice due = second(issued);
        LocalDate notice = due.dueDate().plusDays(10);
        LocalDate suspension = notice.plusDays(30);
        sweep.sweep(issued.fixtures().tenant, notice, issued.id());
        sweep.sweep(issued.fixtures().tenant, suspension, issued.id());
        // Lettrage dont la remise en vigueur échoue sous son point de reprise : l'échéance est payée, sa procédure
        // reste ouverte et le contrat suspendu ; aucune autre échéance n'est due dans les trente jours.
        OwnerDatabase.execute("""
                create function policy.test_dunning_failure() returns trigger language plpgsql
                    as $$ begin raise exception 'échec simulé'; end $$;
                create trigger test_dunning_failure before update on policy.dunning for each row
                    when (old.invoice_id = '%s') execute function policy.test_dunning_failure();
                """.formatted(due.id()));
        try {
            issued.as(() -> payments.request(AGENT,
                    new PaymentInput("CASH", null, null, null, "Mamadou Diallo").forInvoice(due.id())));
        } finally {
            OwnerDatabase.execute("""
                    drop trigger test_dunning_failure on policy.dunning;
                    drop function policy.test_dunning_failure();
                    """);
        }
        assertThat(issued.as(() -> dunnings.find(due.id()))).get()
                .satisfies(dunning -> assertThat(dunning.open()).isTrue());
        LocalDate retry = suspension.plusDays(2);

        sweep.sweep(issued.fixtures().tenant, retry, issued.id());

        assertThat(issued.as(() -> dunnings.find(due.id()))).get()
                .satisfies(dunning -> assertThat(dunning.outcome()).isEqualTo(Dunning.PAID));
        assertThat(issued.as(() -> lifecycle.coverage(AGENT, issued.id(), retry.plusDays(1), null)).status())
                .isEqualTo(PolicyStatus.IN_FORCE);
    }

    @Test
    void un_echec_n_arrete_pas_la_passe() {
        Issued broken = quarterly();
        Quote ready = broken.fixtures().ready(start());
        broken.as(() -> payments.request(AGENT, ready.id(),
                new PaymentInput("CASH", null, null, null, "Mamadou Diallo")));
        Issued sound = new Issued(broken.fixtures(), broken.as(() -> policies.bind(AGENT, ready.id(), ANY)));
        Invoice orphan = second(broken);
        OwnerDatabase.execute("update billing.invoice set subject_id = gen_random_uuid() where subject_id = '%s'"
                .formatted(broken.id()));
        LocalDate notice = second(sound).dueDate().plusDays(10);

        ReceivablesSweep.Result result = sweep.sweep(broken.fixtures().tenant, notice, null);

        assertThat(result).isEqualTo(new ReceivablesSweep.Result(1, 1, 0, 0, 1));
        assertThat(sound.as(() -> dunnings.find(second(sound).id()))).isPresent();
        assertThat(sound.as(() -> dunnings.find(orphan.id()))).isEmpty();
    }
}
