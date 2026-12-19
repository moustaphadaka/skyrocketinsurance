package com.skyrocket.kernel.money;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.math.RoundingMode;
import org.junit.jupiter.api.Test;

class RoundingRuleTest {

    private final RoundingRule gnf = RoundingRule.GNF_INVOICE_TOTAL;

    @Test
    void la_regle_gnf_arrondit_a_la_centaine_au_plus_proche() {
        // Décision n°21 : total de quittance arrondi à la centaine ; mode HALF_UP à confirmer.
        assertThat(gnf.increment()).isEqualByComparingTo("100");
        assertThat(gnf.mode()).isEqualTo(RoundingMode.HALF_UP);
        assertThat(gnf.apply(new BigDecimal("1685049"))).isEqualByComparingTo("1685000");
        assertThat(gnf.apply(new BigDecimal("1685050"))).isEqualByComparingTo("1685100");
        assertThat(gnf.apply(new BigDecimal("1685000"))).isEqualByComparingTo("1685000");
        assertThat(gnf.apply(new BigDecimal("49.9999"))).isEqualByComparingTo("0");
    }

    @Test
    void le_resultat_n_a_pas_de_decimale_superflue() {
        assertThat(gnf.apply(new BigDecimal("1685049.5")).scale()).isLessThanOrEqualTo(0);
    }

    @Test
    void un_increment_decimal_est_pris_en_charge() {
        RoundingRule cinqCentimes = new RoundingRule(new BigDecimal("0.05"), RoundingMode.HALF_UP);

        assertThat(cinqCentimes.apply(new BigDecimal("12.37"))).isEqualByComparingTo("12.35");
        assertThat(cinqCentimes.apply(new BigDecimal("12.38"))).isEqualByComparingTo("12.40");
    }

    @Test
    void l_increment_est_strictement_positif() {
        assertThatThrownBy(() -> new RoundingRule(BigDecimal.ZERO, RoundingMode.HALF_UP))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new RoundingRule(new BigDecimal("-100"), RoundingMode.HALF_UP))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
