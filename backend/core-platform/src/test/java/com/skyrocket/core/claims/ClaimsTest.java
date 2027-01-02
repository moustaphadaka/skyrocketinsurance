package com.skyrocket.core.claims;

import static com.skyrocket.core.billing.BillingFixtures.AGENT;
import static com.skyrocket.core.billing.BillingFixtures.ANY;
import static com.skyrocket.core.billing.BillingFixtures.BROKER;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

import com.skyrocket.core.billing.BillingFixtures;
import com.skyrocket.core.billing.CashDesk;
import com.skyrocket.core.billing.PaymentInput;
import com.skyrocket.core.billing.PaymentService;
import com.skyrocket.core.claims.ClaimDeclarationInput.ThirdParty;
import com.skyrocket.core.claims.ClaimDeclarationInput.Victim;
import com.skyrocket.core.claims.ClaimDeclarationInput.Witness;
import com.skyrocket.core.common.security.Actor;
import com.skyrocket.core.messaging.internal.MemoryMessageBox;
import com.skyrocket.core.policy.Policy;
import com.skyrocket.core.policy.PolicyLifecycle;
import com.skyrocket.core.policy.PolicyService;
import com.skyrocket.core.policy.SuspensionReason;
import com.skyrocket.core.quote.Quote;
import com.skyrocket.core.quote.QuoteFixtures;
import com.skyrocket.core.quote.QuoteService;
import com.skyrocket.core.support.IntegrationTest;
import com.skyrocket.core.support.OwnerDatabase;
import com.skyrocket.kernel.error.BusinessException;
import com.skyrocket.kernel.error.ErrorCode;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.function.LongConsumer;
import java.util.function.Supplier;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.event.ApplicationEvents;
import org.springframework.test.context.event.RecordApplicationEvents;

/** Déclaration d'un sinistre, vérification de la garantie et décisions du gestionnaire (§6.1 à §6.3). */
@RecordApplicationEvents
class ClaimsTest extends IntegrationTest {

    static final Actor HANDLER = new Actor("sub-sinistres", "sinistres", Set.of("CLAIMS_HANDLER"));

    @Autowired
    Claims claims;

    @Autowired
    PolicyService policies;

    @Autowired
    PolicyLifecycle lifecycle;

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

    /** Contrat RC (formule TIERS) émis aujourd'hui, payé en espèces : la garantie court depuis le paiement. */
    private Issued issued() {
        BillingFixtures fixtures = BillingFixtures.withBank(quotes, box);
        Quote ready = fixtures.ready(LocalDate.now(ZoneOffset.UTC));
        fixtures.as(() -> desk.current(AGENT).orElseGet(() -> desk.open(AGENT, BigDecimal.ZERO)));
        fixtures.as(() -> payments.request(AGENT, ready.id(),
                new PaymentInput("CASH", null, null, null, "Mamadou Diallo")));
        return new Issued(fixtures, fixtures.as(() -> policies.bind(AGENT, ready.id(), ANY)));
    }

    /** Recule la prise d'effet du contrat : ni sinistre précoce, ni autre changement de la frise. */
    private static void startedDaysAgo(Issued issued, int days) {
        OwnerDatabase.execute("update policy.policy set starts_at = starts_at - interval '%d days' where id = '%s'"
                .formatted(days, issued.policy().id()));
    }

    private static ClaimDeclarationInput declaration(UUID policyId, ClaimNature nature, Instant occurredAt) {
        return new ClaimDeclarationInput(policyId, occurredAt, "Carrefour Bambeto, Conakry", new BigDecimal("9.5910"),
                new BigDecimal("-13.6370"), nature, "Choc arrière au feu rouge de Bambeto.", "PV-2027-0042", true,
                "Mamadou Diallo", null, null,
                List.of(new ThirdParty("Ibrahima Sow", "RC-1234-AB", "NSIA Guinée", "CB-998877")),
                List.of(new Victim("Ibrahima Sow", false)), List.of(new Witness("Aïssatou Bah", "+224620000001")));
    }

    /** L'instant présent, postérieur au paiement donc à la prise d'effet du contrat émis avant. */
    private static Instant justNow() {
        return Instant.now();
    }

    private static BusinessException refusal(Issued issued, Supplier<?> action) {
        Throwable thrown = catchThrowable(() -> issued.as(action));
        assertThat(thrown).isInstanceOf(BusinessException.class);
        return (BusinessException) thrown;
    }

    private static CheckOutcome outcome(Claim claim, CheckCode code) {
        return claim.checks().stream().filter(c -> c.code() == code).findFirst().orElseThrow().outcome();
    }

    private static List<String> claimTasks(Issued issued) {
        return QuoteFixtures.tasks(issued.fixtures().tenant).stream().filter(t -> t.startsWith("CLAIM")).toList();
    }

    private static int audited(String action, UUID claimId) {
        return OwnerDatabase.queryForInt("select count(*) from audit.entry where action = '" + action
                + "' and object_type = 'CLAIM' and object_id = '" + claimId + "'");
    }

    private static LongConsumer version(long expected) {
        return current -> {
            if (current != expected) {
                throw new BusinessException(ErrorCode.PRECONDITION_FAILED,
                        com.skyrocket.kernel.error.LocalizedMessage.same("périmé"));
            }
        };
    }

    @Test
    void un_sinistre_sans_reserve_s_ouvre_seul() {
        Issued issued = issued();
        startedDaysAgo(issued, 40);

        Claim claim = issued.as(() -> claims.declare(AGENT, declaration(issued.policy().id(), ClaimNature.COLLISION,
                justNow())));

        assertThat(claim.status()).isEqualTo(ClaimStatus.OPEN);
        assertThat(claim.number()).matches("SIN-\\d{4}-000001");
        assertThat(claim.policyNumber()).isEqualTo(issued.policy().number());
        assertThat(claim.partyName()).isEqualTo(issued.policy().partyName());
        assertThat(claim.declaredBy()).isEqualTo("agent");
        assertThat(claim.thirdParties()).extracting(ThirdParty::plate).containsExactly("RC-1234-AB");
        assertThat(claim.checks()).extracting(CoverageCheck::outcome)
                .containsOnly(CheckOutcome.PASSED, CheckOutcome.NOT_APPLICABLE);
        assertThat(claimTasks(issued)).isEmpty();
        assertThat(issued.as(() -> claims.history(AGENT, claim.id()))).extracting(ClaimTransition::to)
                .containsExactly(ClaimStatus.DECLARED, ClaimStatus.OPEN);
        assertThat(audited("claim.declared", claim.id())).isEqualTo(1);
        assertThat(audited("claim.opened", claim.id())).isEqualTo(1);
        assertThat(events.stream(ClaimDeclared.class).filter(e -> e.claimId().equals(claim.id()))).hasSize(1);
    }

    @Test
    void un_sinistre_precoce_va_au_gestionnaire_avec_une_tache() {
        Issued issued = issued();

        Claim claim = issued.as(() -> claims.declare(AGENT, declaration(issued.policy().id(), ClaimNature.COLLISION,
                justNow())));

        assertThat(claim.status()).isEqualTo(ClaimStatus.COVERAGE_REVIEW);
        assertThat(outcome(claim, CheckCode.EARLY_CLAIM)).isEqualTo(CheckOutcome.WARNING);
        assertThat(outcome(claim, CheckCode.IN_FORCE)).isEqualTo(CheckOutcome.PASSED);
        assertThat(outcome(claim, CheckCode.PREMIUM_PAID)).isEqualTo(CheckOutcome.PASSED);
        assertThat(outcome(claim, CheckCode.COVERAGE)).isEqualTo(CheckOutcome.PASSED);
        assertThat(outcome(claim, CheckCode.DECLARATION_DELAY)).isEqualTo(CheckOutcome.PASSED);
        assertThat(claimTasks(issued))
                .containsExactly("CLAIM_COVERAGE_REVIEW OPEN - CLAIMS_HANDLER /sinistres/" + claim.id());
    }

    @Test
    void un_vol_sur_un_contrat_rc_seule_n_est_pas_couvert() {
        Issued issued = issued();

        Claim claim = issued.as(() -> claims.declare(AGENT, declaration(issued.policy().id(), ClaimNature.THEFT,
                justNow())));

        assertThat(outcome(claim, CheckCode.COVERAGE)).isEqualTo(CheckOutcome.FAILED);
        assertThat(claim.status()).isEqualTo(ClaimStatus.COVERAGE_REVIEW);
        BusinessException withoutReason = refusal(issued, () -> claims.open(HANDLER, claim.id(), ANY, " "));
        assertThat(withoutReason.code()).isEqualTo(ErrorCode.VALIDATION_FAILED);
        assertThat(withoutReason.violations()).extracting(v -> v.pointer()).containsExactly("/reason");

        Claim opened = issued.as(() -> claims.open(HANDLER, claim.id(), ANY, "Vol avec violence : geste commercial."));

        assertThat(opened.status()).isEqualTo(ClaimStatus.OPEN);
        assertThat(opened.decisionMotive()).isEqualTo("Vol avec violence : geste commercial.");
        assertThat(opened.decidedBy()).isEqualTo("sinistres");
        assertThat(claimTasks(issued)).containsExactly(
                "CLAIM_COVERAGE_REVIEW COMPLETED OPENED CLAIMS_HANDLER /sinistres/" + claim.id());
        assertThat(issued.as(() -> claims.history(HANDLER, claim.id()))).extracting(ClaimTransition::to)
                .containsExactly(ClaimStatus.DECLARED, ClaimStatus.COVERAGE_REVIEW, ClaimStatus.OPEN);
        assertThat(audited("claim.opened", claim.id())).isEqualTo(1);
    }

    @Test
    void un_sinistre_pendant_une_suspension_n_est_pas_couvert() {
        Issued issued = issued();
        LocalDate today = LocalDate.now(ZoneOffset.UTC);
        issued.as(() -> lifecycle.suspend(AGENT, issued.policy().id(), ANY, today,
                SuspensionReason.VEHICLE_IMMOBILISED, null));
        issued.as(() -> lifecycle.reinstate(AGENT, issued.policy().id(), ANY, today.plusDays(1), true));

        Claim claim = issued.as(() -> claims.declare(AGENT, declaration(issued.policy().id(), ClaimNature.COLLISION,
                justNow())));

        assertThat(outcome(claim, CheckCode.IN_FORCE)).isEqualTo(CheckOutcome.FAILED);
        assertThat(claim.checks().getFirst().message().fr()).contains("suspendu");
    }

    @Test
    void une_echeance_payee_apres_le_sinistre_est_a_verifier() {
        Issued issued = issued();
        startedDaysAgo(issued, 40);
        OwnerDatabase.execute("update billing.invoice set paid_at = now() + interval '1 hour' where subject_id = '%s'"
                .formatted(issued.policy().id()));

        Claim claim = issued.as(() -> claims.declare(AGENT, declaration(issued.policy().id(), ClaimNature.COLLISION,
                justNow())));

        assertThat(outcome(claim, CheckCode.PREMIUM_PAID)).isEqualTo(CheckOutcome.WARNING);
        assertThat(claim.status()).isEqualTo(ClaimStatus.COVERAGE_REVIEW);
    }

    @Test
    void le_refus_est_motive_et_une_decision_ne_se_prend_qu_une_fois() {
        Issued issued = issued();
        Claim claim = issued.as(() -> claims.declare(AGENT, declaration(issued.policy().id(), ClaimNature.THEFT,
                justNow())));

        assertThat(refusal(issued, () -> claims.reject(HANDLER, claim.id(), ANY, null, "Hors garantie")).violations())
                .extracting(v -> v.pointer()).containsExactly("/reason");
        assertThat(refusal(issued, () -> claims.reject(HANDLER, claim.id(), ANY, RejectionReason.NOT_COVERED, ""))
                .violations()).extracting(v -> v.pointer()).containsExactly("/motive");
        assertThat(refusal(issued, () -> claims.reject(HANDLER, claim.id(), version(claim.version() + 1),
                RejectionReason.NOT_COVERED, "Vol non souscrit.")).code()).isEqualTo(ErrorCode.PRECONDITION_FAILED);

        Claim rejected = issued.as(() -> claims.reject(HANDLER, claim.id(), version(claim.version()),
                RejectionReason.NOT_COVERED, "Vol non souscrit."));

        assertThat(rejected.status()).isEqualTo(ClaimStatus.REJECTED);
        assertThat(rejected.rejectionReason()).isEqualTo(RejectionReason.NOT_COVERED);
        assertThat(claimTasks(issued)).containsExactly(
                "CLAIM_COVERAGE_REVIEW COMPLETED REJECTED CLAIMS_HANDLER /sinistres/" + claim.id());
        assertThat(audited("claim.rejected", claim.id())).isEqualTo(1);
        assertThat(refusal(issued, () -> claims.open(HANDLER, claim.id(), ANY, "Finalement couvert")).code())
                .isEqualTo(ErrorCode.INVALID_STATE_TRANSITION);
    }

    @Test
    void seul_le_gestionnaire_ou_l_administrateur_decide() {
        Issued issued = issued();
        Claim claim = issued.as(() -> claims.declare(AGENT, declaration(issued.policy().id(), ClaimNature.THEFT,
                justNow())));

        assertThat(refusal(issued, () -> claims.open(AGENT, claim.id(), ANY, "Je décide")).code())
                .isEqualTo(ErrorCode.ACCESS_DENIED);
        assertThat(refusal(issued, () -> claims.reject(BROKER, claim.id(), ANY, RejectionReason.OTHER, "Non")).code())
                .isEqualTo(ErrorCode.ACCESS_DENIED);
    }

    @Test
    void une_declaration_fausse_rend_400_avec_ses_pointeurs() {
        Issued issued = issued();
        UUID policy = issued.policy().id();
        ClaimDeclarationInput future = declaration(policy, ClaimNature.COLLISION, justNow().plus(Duration.ofHours(2)));
        ClaimDeclarationInput empty = new ClaimDeclarationInput(policy, null, " ", new BigDecimal("91"), null, null, "",
                null, false, null, null, null, List.of(), List.of(new Victim(" ", true)), List.of());

        assertThat(refusal(issued, () -> claims.declare(AGENT, future)).violations()).extracting(v -> v.pointer())
                .containsExactly("/occurredAt");
        assertThat(refusal(issued, () -> claims.declare(AGENT, empty)).violations()).extracting(v -> v.pointer())
                .containsExactlyInAnyOrder("/occurredAt", "/place", "/latitude", "/nature", "/circumstances",
                        "/victims/0/name");
        assertThat(refusal(issued, () -> claims.declare(AGENT,
                declaration(UUID.randomUUID(), ClaimNature.COLLISION, justNow()))).code())
                .isEqualTo(ErrorCode.RESOURCE_NOT_FOUND);
    }

    @Test
    void les_sinistres_se_numerotent_et_se_listent_par_etat() {
        Issued issued = issued();
        UUID policy = issued.policy().id();
        Claim first = issued.as(() -> claims.declare(AGENT, declaration(policy, ClaimNature.THEFT, justNow())));
        Claim second = issued.as(() -> claims.declare(HANDLER, declaration(policy, ClaimNature.COLLISION, justNow())));

        assertThat(first.number()).endsWith("-000001");
        assertThat(second.number()).endsWith("-000002");
        assertThat(issued.as(() -> claims.list(HANDLER, new ClaimFilter(null, policy, null), 10, null)))
                .extracting(Claim::number).containsExactly(second.number(), first.number());
        assertThat(issued.as(() -> claims.list(HANDLER, new ClaimFilter(ClaimStatus.OPEN, null, null), 10, null)))
                .isEmpty();
        assertThat(issued.as(() -> claims.list(HANDLER, new ClaimFilter(null, null, first.number()), 10, null)))
                .extracting(Claim::id).containsExactly(first.id());
        assertThat(issued.as(() -> claims.list(HANDLER, new ClaimFilter(null, null, null), 1, second.id().toString())))
                .extracting(Claim::id).containsExactly(first.id());
    }

    @Test
    void le_courtier_ne_voit_que_les_sinistres_qu_il_a_declares() {
        Issued issued = issued();
        UUID policy = issued.policy().id();
        Claim mine = issued.as(() -> claims.declare(BROKER, declaration(policy, ClaimNature.COLLISION, justNow())));
        Claim theirs = issued.as(() -> claims.declare(AGENT, declaration(policy, ClaimNature.COLLISION, justNow())));

        assertThat(issued.as(() -> claims.find(BROKER, mine.id())).declaredBy()).isEqualTo("courtier");
        assertThat(refusal(issued, () -> claims.find(BROKER, theirs.id())).code())
                .isEqualTo(ErrorCode.RESOURCE_NOT_FOUND);
        assertThat(issued.as(() -> claims.list(BROKER, new ClaimFilter(null, null, null), 10, null)))
                .extracting(Claim::id).containsExactly(mine.id());
        assertThat(issued.as(() -> claims.list(AGENT, new ClaimFilter(null, null, null), 10, null)))
                .extracting(Claim::id).containsExactly(theirs.id(), mine.id());
    }
}
