package com.skyrocket.core.policy;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.skyrocket.core.policy.PolicyTimeline.Reinstated;
import com.skyrocket.core.policy.PolicyTimeline.Segment;
import com.skyrocket.kernel.error.BusinessException;
import com.skyrocket.kernel.error.ErrorCode;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import org.junit.jupiter.api.Test;

class PolicyTimelineTest {

    private static final LocalDate START = LocalDate.of(2027, 1, 1);
    private static final LocalDate ENDS_ON = LocalDate.of(2027, 12, 31);
    private static final List<Segment> NEW = PolicyTimeline.issued(START, ENDS_ON);

    @Test
    void l_emission_ouvre_une_periode_en_vigueur_jusqu_au_terme() {
        assertThat(NEW).containsExactly(new Segment(PolicyStatus.IN_FORCE, START, ENDS_ON.plusDays(1)));
        assertThat(PolicyTimeline.statusOn(NEW, LocalDate.of(2027, 6, 1), ENDS_ON)).isEqualTo(PolicyStatus.IN_FORCE);
    }

    @Test
    void suspendre_coupe_la_periode_en_vigueur() {
        List<Segment> suspended = PolicyTimeline.suspend(NEW, LocalDate.of(2027, 3, 1), ENDS_ON);

        assertThat(suspended).containsExactly(
                new Segment(PolicyStatus.IN_FORCE, START, LocalDate.of(2027, 3, 1)),
                new Segment(PolicyStatus.SUSPENDED, LocalDate.of(2027, 3, 1), ENDS_ON.plusDays(1)));
        assertThat(PolicyTimeline.statusOn(suspended, LocalDate.of(2027, 2, 28), ENDS_ON))
                .isEqualTo(PolicyStatus.IN_FORCE);
        assertThat(PolicyTimeline.statusOn(suspended, LocalDate.of(2027, 3, 1), ENDS_ON))
                .isEqualTo(PolicyStatus.SUSPENDED);
    }

    @Test
    void remettre_en_vigueur_avec_report_decale_le_terme() {
        List<Segment> suspended = PolicyTimeline.suspend(NEW, LocalDate.of(2027, 3, 1), ENDS_ON);

        Reinstated reinstated = PolicyTimeline.reinstate(suspended, LocalDate.of(2027, 3, 11), ENDS_ON, true);

        assertThat(reinstated.endsOn()).isEqualTo(LocalDate.of(2028, 1, 10));
        assertThat(reinstated.segments()).containsExactly(
                new Segment(PolicyStatus.IN_FORCE, START, LocalDate.of(2027, 3, 1)),
                new Segment(PolicyStatus.SUSPENDED, LocalDate.of(2027, 3, 1), LocalDate.of(2027, 3, 11)),
                new Segment(PolicyStatus.IN_FORCE, LocalDate.of(2027, 3, 11), LocalDate.of(2028, 1, 11)));
        assertThat(PolicyTimeline.statusOn(reinstated.segments(), LocalDate.of(2028, 1, 10), reinstated.endsOn()))
                .isEqualTo(PolicyStatus.IN_FORCE);
    }

    @Test
    void remettre_en_vigueur_sans_report_garde_le_terme() {
        List<Segment> suspended = PolicyTimeline.suspend(NEW, LocalDate.of(2027, 3, 1), ENDS_ON);

        Reinstated reinstated = PolicyTimeline.reinstate(suspended, LocalDate.of(2027, 3, 11), ENDS_ON, false);

        assertThat(reinstated.endsOn()).isEqualTo(ENDS_ON);
        assertThat(reinstated.segments()).last()
                .isEqualTo(new Segment(PolicyStatus.IN_FORCE, LocalDate.of(2027, 3, 11), ENDS_ON.plusDays(1)));
    }

    @Test
    void resilier_rend_le_contrat_resilie_sans_fin() {
        List<Segment> cancelled = PolicyTimeline.cancel(NEW, LocalDate.of(2027, 4, 10));

        assertThat(cancelled).containsExactly(
                new Segment(PolicyStatus.IN_FORCE, START, LocalDate.of(2027, 4, 10)),
                new Segment(PolicyStatus.CANCELLED, LocalDate.of(2027, 4, 10), null));
        assertThat(PolicyTimeline.statusOn(cancelled, LocalDate.of(2029, 1, 1), ENDS_ON))
                .isEqualTo(PolicyStatus.CANCELLED);
    }

    @Test
    void resilier_un_contrat_suspendu() {
        List<Segment> suspended = PolicyTimeline.suspend(NEW, LocalDate.of(2027, 3, 1), ENDS_ON);

        List<Segment> cancelled = PolicyTimeline.cancel(suspended, LocalDate.of(2027, 3, 20));

        assertThat(cancelled).containsExactly(
                new Segment(PolicyStatus.IN_FORCE, START, LocalDate.of(2027, 3, 1)),
                new Segment(PolicyStatus.SUSPENDED, LocalDate.of(2027, 3, 1), LocalDate.of(2027, 3, 20)),
                new Segment(PolicyStatus.CANCELLED, LocalDate.of(2027, 3, 20), null));
    }

    @Test
    void apres_le_terme_le_contrat_se_lit_expire() {
        assertThat(PolicyTimeline.statusOn(NEW, ENDS_ON.plusDays(1), ENDS_ON)).isEqualTo(PolicyStatus.EXPIRED);
        List<Segment> suspended = PolicyTimeline.suspend(NEW, LocalDate.of(2027, 3, 1), ENDS_ON);
        assertThat(PolicyTimeline.statusOn(suspended, ENDS_ON.plusDays(1), ENDS_ON)).isEqualTo(PolicyStatus.EXPIRED);
    }

    @Test
    void avant_le_debut_le_contrat_se_lit_en_vigueur() {
        assertThat(PolicyTimeline.statusOn(NEW, START.minusDays(3), ENDS_ON)).isEqualTo(PolicyStatus.IN_FORCE);
    }

    @Test
    void transitions_refusees() {
        List<Segment> suspended = PolicyTimeline.suspend(NEW, LocalDate.of(2027, 3, 1), ENDS_ON);
        List<Segment> cancelled = PolicyTimeline.cancel(NEW, LocalDate.of(2027, 3, 1));

        assertRefused(() -> PolicyTimeline.suspend(suspended, LocalDate.of(2027, 4, 1), ENDS_ON));
        assertRefused(() -> PolicyTimeline.suspend(cancelled, LocalDate.of(2027, 4, 1), ENDS_ON));
        assertRefused(() -> PolicyTimeline.reinstate(NEW, LocalDate.of(2027, 4, 1), ENDS_ON, false));
        assertRefused(() -> PolicyTimeline.reinstate(cancelled, LocalDate.of(2027, 4, 1), ENDS_ON, false));
        assertRefused(() -> PolicyTimeline.cancel(cancelled, LocalDate.of(2027, 4, 1)));
        // La remise en vigueur ne peut pas précéder la suspension.
        assertRefused(() -> PolicyTimeline.reinstate(suspended, LocalDate.of(2027, 2, 1), ENDS_ON, false));
    }

    @Test
    void ristourne_au_prorata_des_jours_non_courus() {
        LocalDate endsOn = LocalDate.of(2026, 12, 31);
        Refund refund = Refund.cancellation(new BigDecimal("365000"), "GNF", LocalDate.of(2026, 1, 1), endsOn,
                LocalDate.of(2026, 4, 11), CancellationReason.VEHICLE_SOLD);

        assertThat(refund.termDays()).isEqualTo(365);
        assertThat(refund.unexpiredDays()).isEqualTo(265);
        assertThat(refund.amount()).isEqualByComparingTo("265000");
        assertThat(refund.currency()).isEqualTo("GNF");
    }

    @Test
    void ristourne_arrondie_au_franc_inferieur() {
        Refund refund = Refund.cancellation(new BigDecimal("100000"), "GNF", LocalDate.of(2026, 1, 1),
                LocalDate.of(2026, 12, 31), LocalDate.of(2026, 12, 31), CancellationReason.INSURED_REQUEST);

        assertThat(refund.unexpiredDays()).isEqualTo(1);
        assertThat(refund.amount()).isEqualByComparingTo("273");
    }

    @Test
    void ristourne_nulle_pour_non_paiement() {
        Refund refund = Refund.cancellation(new BigDecimal("365000"), "GNF", LocalDate.of(2026, 1, 1),
                LocalDate.of(2026, 12, 31), LocalDate.of(2026, 4, 11), CancellationReason.NON_PAYMENT);

        assertThat(refund.amount()).isEqualByComparingTo("0");
        assertThat(refund.unexpiredDays()).isEqualTo(265);
    }

    @Test
    void ristourne_bornee_a_la_prime_nette() {
        Refund first = Refund.cancellation(new BigDecimal("365000"), "GNF", LocalDate.of(2026, 1, 1),
                LocalDate.of(2026, 12, 31), LocalDate.of(2026, 1, 1), CancellationReason.DEATH);
        Refund before = Refund.cancellation(new BigDecimal("365000"), "GNF", LocalDate.of(2026, 1, 1),
                LocalDate.of(2026, 12, 31), LocalDate.of(2025, 12, 1), CancellationReason.DEATH);

        assertThat(first.amount()).isEqualByComparingTo("365000");
        assertThat(before.amount()).isEqualByComparingTo("365000");
        assertThat(before.unexpiredDays()).isEqualTo(365);
    }

    @Test
    void motifs_de_l_assureur() {
        assertThat(CancellationReason.NON_PAYMENT.insurerInitiated()).isTrue();
        assertThat(CancellationReason.AFTER_CLAIM.insurerInitiated()).isTrue();
        assertThat(CancellationReason.AGGRAVATION_REFUSED.insurerInitiated()).isTrue();
        assertThat(CancellationReason.VEHICLE_SOLD.insurerInitiated()).isFalse();
        assertThat(SuspensionReason.UNPAID_PREMIUM.insurerInitiated()).isTrue();
        assertThat(SuspensionReason.VEHICLE_IMMOBILISED.insurerInitiated()).isFalse();
    }

    private static void assertRefused(org.assertj.core.api.ThrowableAssert.ThrowingCallable action) {
        assertThatThrownBy(action)
                .isInstanceOfSatisfying(BusinessException.class,
                        error -> assertThat(error.code()).isEqualTo(ErrorCode.INVALID_STATE_TRANSITION));
    }
}
