package com.skyrocket.core.billing;

import static com.skyrocket.core.billing.BillingFixtures.ADMIN;
import static com.skyrocket.core.billing.BillingFixtures.ADMIN2;
import static com.skyrocket.core.billing.BillingFixtures.AGENT;
import static com.skyrocket.core.billing.BillingFixtures.ANY;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

import com.skyrocket.core.messaging.internal.MemoryMessageBox;
import com.skyrocket.core.org.AdminCodeService;
import com.skyrocket.core.org.OnBehalfRequest;
import com.skyrocket.core.quote.Quote;
import com.skyrocket.core.quote.QuoteFixtures;
import com.skyrocket.core.quote.QuoteService;
import com.skyrocket.core.support.IntegrationTest;
import com.skyrocket.core.support.OwnerDatabase;
import com.skyrocket.kernel.error.BusinessException;
import com.skyrocket.kernel.error.ErrorCode;
import java.util.Arrays;
import java.util.List;
import java.util.function.Supplier;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * Virement et chèque déclarés validés au nom d'un autre administrateur (ADR-0049) : le déclarant seul en poste confirme
 * ou rejette avec son motif et son code ; l'état de la demande reste exigé.
 */
class OfflinePaymentOnBehalfTest extends IntegrationTest {

    static final String CODE = "48213907";
    static final String REASON = "Seul administrateur à l'agence ce jour";
    static final OnBehalfRequest ON_BEHALF = new OnBehalfRequest(REASON, CODE);

    @Autowired
    PaymentService payments;

    @Autowired
    QuoteService quotes;

    @Autowired
    MemoryMessageBox box;

    @Autowired
    AdminCodeService codes;

    private BillingFixtures fixtures() {
        BillingFixtures fixtures = BillingFixtures.withBank(quotes, box);
        fixtures.as(() -> codes.define(ADMIN, CODE, null));
        fixtures.as(() -> codes.define(ADMIN2, "52719384", null));
        return fixtures;
    }

    private static BusinessException refusal(BillingFixtures fixtures, Supplier<?> action) {
        Throwable thrown = catchThrowable(() -> fixtures.as(action));
        assertThat(thrown).isInstanceOf(BusinessException.class);
        return (BusinessException) thrown;
    }

    private PaymentRequest transfer(BillingFixtures fixtures, Quote ready) {
        return fixtures.as(() -> payments.request(ADMIN, ready.id(),
                new PaymentInput("BANK_TRANSFER", null, "VIR-778899", null, null)));
    }

    /** Tâches du locataire, « TYPE ÉTAT ISSUE FILE », sans l'avis de définition des codes. */
    private static List<String> tasks(BillingFixtures fixtures) {
        return QuoteFixtures.tasks(fixtures.tenant).stream()
                .filter(task -> !task.endsWith("/administration/utilisateurs"))
                .map(task -> String.join(" ", Arrays.asList(task.split(" ")).subList(0, 4)))
                .toList();
    }

    private static String audit(BillingFixtures fixtures, String action) {
        return OwnerDatabase.queryForString("select details::text from audit.entry where tenant_id = '"
                + fixtures.tenant + "' and action = '" + action + "' order by sequence desc limit 1");
    }

    @Test
    void le_declarant_valide_son_virement_au_nom_d_un_autre_administrateur() {
        BillingFixtures fixtures = fixtures();
        Quote ready = fixtures.ready();
        PaymentRequest declared = transfer(fixtures, ready);

        assertThat(payments.allowedActions(ADMIN, declared)).containsExactly("cancel", "confirmOnBehalf", "rejectOnBehalf");
        assertThat(payments.allowedActions(ADMIN2, declared)).containsExactly("cancel", "confirm", "reject");

        PaymentRequest confirmed = fixtures.as(() -> payments.confirm(ADMIN, declared.id(), null, ON_BEHALF, ANY));

        assertThat(confirmed.status()).isEqualTo(PaymentStatus.CONFIRMED);
        assertThat(confirmed.details().confirmedBy()).isEqualTo("adm");
        assertThat(confirmed.details().onBehalfReason()).isEqualTo(REASON);
        assertThat(audit(fixtures, "payment.confirmed")).contains("\"onBehalf\": true",
                "\"onBehalfOf\": \"TENANT_ADMIN\"", "\"fourEyesLifted\": true", "\"onBehalfReason\": \"" + REASON + "\"")
                .doesNotContain(CODE);
        assertThat(tasks(fixtures)).containsExactly(
                "PAYMENT_VALIDATION COMPLETED CONFIRMED_ON_BEHALF TENANT_ADMIN",
                "INFORMATION_NOTICE OPEN - TENANT_ADMIN");
    }

    @Test
    void le_declarant_rejette_son_virement_au_nom_d_un_autre_avec_son_motif() {
        BillingFixtures fixtures = fixtures();
        PaymentRequest declared = transfer(fixtures, fixtures.ready());

        PaymentRequest rejected = fixtures.as(() -> payments.reject(ADMIN, declared.id(), "Virement introuvable.",
                ON_BEHALF, ANY));

        assertThat(rejected.status()).isEqualTo(PaymentStatus.FAILED);
        assertThat(rejected.failureReason()).isEqualTo("Virement introuvable.");
        assertThat(rejected.details().onBehalfReason()).isEqualTo(REASON);
        assertThat(audit(fixtures, "payment.failed")).contains("\"reason\": \"Virement introuvable.\"",
                "\"onBehalfReason\": \"" + REASON + "\"");
        assertThat(tasks(fixtures)).containsExactly(
                "PAYMENT_VALIDATION COMPLETED REJECTED_ON_BEHALF TENANT_ADMIN",
                "INFORMATION_NOTICE OPEN - TENANT_ADMIN");
    }

    @Test
    void un_paiement_deja_regle_reste_refuse() {
        BillingFixtures fixtures = fixtures();
        PaymentRequest declared = transfer(fixtures, fixtures.ready());
        fixtures.as(() -> payments.confirm(ADMIN2, declared.id(), null, null, ANY));

        assertThat(refusal(fixtures, () -> payments.confirm(ADMIN, declared.id(), null, ON_BEHALF, ANY)).code())
                .isEqualTo(ErrorCode.INVALID_STATE_TRANSITION);
    }

    @Test
    void un_autre_administrateur_n_a_pas_de_recours() {
        BillingFixtures fixtures = fixtures();
        PaymentRequest declared = fixtures.as(() -> payments.request(AGENT, fixtures.ready().id(),
                new PaymentInput("BANK_TRANSFER", null, "VIR-1", null, null)));

        assertThat(refusal(fixtures, () -> payments.confirm(ADMIN, declared.id(), null, ON_BEHALF, ANY)).code())
                .isEqualTo(ErrorCode.ON_BEHALF_NOT_NEEDED);
        assertThat(payments.allowedActions(ADMIN, declared)).containsExactly("cancel", "confirm", "reject");
    }
}
