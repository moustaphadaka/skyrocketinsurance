package com.skyrocket.core.billing;

import static org.assertj.core.api.Assertions.assertThat;

import com.skyrocket.core.product.CommissionSchedule;
import com.skyrocket.core.product.CommissionSchedule.CoverageCommission;
import com.skyrocket.core.product.SalePrice.SaleCoverage;
import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;
import org.junit.jupiter.api.Test;

class CommissionRulesTest {

    private static final List<SaleCoverage> PRIMES = List.of(
            new SaleCoverage("RC", new BigDecimal("60000")), new SaleCoverage("DOMMAGES", new BigDecimal("40000")));

    private static final CommissionSchedule BAREME = new CommissionSchedule(List.of(
            new CoverageCommission("RC", "AUTO_RC", Map.of("GENERAL_AGENT", new BigDecimal("10"), "BROKER", new BigDecimal("12"))),
            new CoverageCommission("DOMMAGES", "AUTO_DOMMAGES",
                    Map.of("GENERAL_AGENT", new BigDecimal("15"), "BROKER", new BigDecimal("18"))),
            new CoverageCommission("VOL", "AUTO_DOMMAGES", Map.of())));

    private static final Function<String, Optional<BigDecimal>> PLAFONDS =
            category -> "AUTO_RC".equals(category) ? Optional.of(BigDecimal.TEN) : Optional.empty();

    private static final Function<String, Optional<BigDecimal>> SANS_PLAFOND = category -> Optional.empty();

    @Test
    void taux_pondere_par_les_primes() {
        assertThat(CommissionRules.effectiveRate(PRIMES, BAREME, "GENERAL_AGENT", PLAFONDS)).isEqualTo("12.0000");
    }

    @Test
    void le_plafond_du_pack_ramene_le_taux() {
        assertThat(CommissionRules.effectiveRate(PRIMES, BAREME, "BROKER", PLAFONDS)).isEqualTo("13.2000");
    }

    @Test
    void sans_plafond_le_taux_n_est_pas_ramene() {
        assertThat(CommissionRules.effectiveRate(PRIMES, BAREME, "BROKER", SANS_PLAFOND)).isEqualTo("14.4000");
    }

    @Test
    void un_canal_sans_taux_donne_zero() {
        assertThat(CommissionRules.effectiveRate(PRIMES, BAREME, "POINT_OF_SALE", PLAFONDS)).isEqualByComparingTo("0");
    }

    @Test
    void une_garantie_absente_du_bareme_compte_pour_zero() {
        List<SaleCoverage> avecVol = List.of(PRIMES.get(0), PRIMES.get(1), new SaleCoverage("VOL", new BigDecimal("100000")));
        List<SaleCoverage> horsBareme = List.of(PRIMES.get(0), PRIMES.get(1), new SaleCoverage("BRIS", new BigDecimal("100000")));

        assertThat(CommissionRules.effectiveRate(avecVol, BAREME, "GENERAL_AGENT", PLAFONDS)).isEqualTo("6.0000");
        assertThat(CommissionRules.effectiveRate(horsBareme, BAREME, "GENERAL_AGENT", PLAFONDS)).isEqualTo("6.0000");
    }

    @Test
    void primes_nulles_donnent_zero() {
        List<SaleCoverage> nulles =
                List.of(new SaleCoverage("RC", BigDecimal.ZERO), new SaleCoverage("DOMMAGES", BigDecimal.ZERO));

        assertThat(CommissionRules.effectiveRate(nulles, BAREME, "BROKER", PLAFONDS)).isEqualByComparingTo("0");
        assertThat(CommissionRules.effectiveRate(List.of(), BAREME, "BROKER", PLAFONDS)).isEqualByComparingTo("0");
    }

    @Test
    void arrondi_a_quatre_decimales() {
        List<SaleCoverage> primes = List.of(new SaleCoverage("RC", BigDecimal.ONE), new SaleCoverage("DOMMAGES", BigDecimal.TWO));

        assertThat(CommissionRules.effectiveRate(primes, BAREME, "GENERAL_AGENT", PLAFONDS)).isEqualTo("13.3333");
    }

    @Test
    void montant_a_la_precision_de_la_devise() {
        assertThat(CommissionRules.amount(new BigDecimal("25750"), new BigDecimal("12.0000"), 0)).isEqualTo("3090");
        assertThat(CommissionRules.amount(new BigDecimal("25755"), new BigDecimal("13.2000"), 0)).isEqualTo("3400");
    }

    @Test
    void un_remboursement_donne_un_montant_negatif() {
        assertThat(CommissionRules.amount(new BigDecimal("-10000"), new BigDecimal("12"), 0)).isEqualTo("-1200");
    }
}
