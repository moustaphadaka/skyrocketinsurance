package com.skyrocket.core.policy;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDate;
import org.junit.jupiter.api.Test;

class RenewalTermsTest {

    @Test
    void la_fenetre_s_ouvre_trente_jours_avant_le_dernier_jour_couvert() {
        RenewalTerms.Window window = RenewalTerms.window(LocalDate.of(2027, 12, 31), 30);

        assertThat(window.opensOn()).isEqualTo(LocalDate.of(2027, 12, 1));
        assertThat(window.closesOn()).isEqualTo(LocalDate.of(2027, 12, 31));
        assertThat(window.contains(LocalDate.of(2027, 11, 30))).isFalse();
        assertThat(window.contains(LocalDate.of(2027, 12, 1))).isTrue();
        assertThat(window.contains(LocalDate.of(2027, 12, 31))).isTrue();
        assertThat(window.contains(LocalDate.of(2028, 1, 1))).isFalse();
    }

    @Test
    void la_periode_suivante_commence_le_lendemain() {
        assertThat(RenewalTerms.next(LocalDate.of(2027, 12, 31), 12))
                .isEqualTo(new RenewalTerms.Period(LocalDate.of(2028, 1, 1), LocalDate.of(2028, 12, 31)));
        assertThat(RenewalTerms.next(LocalDate.of(2028, 1, 31), 1))
                .isEqualTo(new RenewalTerms.Period(LocalDate.of(2028, 2, 1), LocalDate.of(2028, 2, 29)));
    }

    @Test
    void un_contrat_annuel_est_a_tacite_reconduction() {
        assertThat(RenewalTerms.mode(12)).isEqualTo(RenewalMode.TACIT);
    }

    @Test
    void un_contrat_d_un_mois_est_temporaire() {
        assertThat(RenewalTerms.mode(1)).isEqualTo(RenewalMode.TEMPORARY);
        assertThat(RenewalTerms.mode(6)).isEqualTo(RenewalMode.TEMPORARY);
    }

    @Test
    void seule_la_decision_de_l_assureur_est_un_motif_de_l_assureur() {
        assertThat(NonRenewalReason.INSURER_DECISION.insurer()).isTrue();
        assertThat(NonRenewalReason.INSURED_REQUEST.insurer()).isFalse();
    }
}
