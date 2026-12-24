package com.skyrocket.core.org;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.util.Set;
import org.junit.jupiter.api.Test;

class PowersTest {

    static Powers powers(Set<String> products, String sum, String discount, int referral, boolean issue, boolean cancel,
            String claim) {
        return new Powers(products, sum == null ? null : new BigDecimal(sum), discount == null ? null : new BigDecimal(discount),
                referral, issue, cancel, claim == null ? null : new BigDecimal(claim));
    }

    @Test
    void restreindre_prend_l_intersection_des_produits_et_le_minimum_des_plafonds() {
        Powers agreement = powers(Set.of("AUTO-PART-GN", "MRH-GN", "DEUX-TROIS-ROUES-GN"), "500000000", "15", 2, true, true,
                "50000000");
        Powers user = powers(Set.of("AUTO-PART-GN", "MRH-GN", "VOYAGE-GN"), "400000000", "20", 1, true, true, "60000000");

        Powers effective = user.restrict(agreement);

        assertThat(effective.products()).containsExactlyInAnyOrder("AUTO-PART-GN", "MRH-GN");
        assertThat(effective.maxSumInsured()).isEqualByComparingTo("400000000");
        assertThat(effective.maxDiscountPercent()).isEqualByComparingTo("15");
        assertThat(effective.referralLevel()).isEqualTo(1);
        assertThat(effective.maxClaimPayment()).isEqualByComparingTo("50000000");
        assertThat(agreement.restrict(user)).isEqualTo(effective);
    }

    @Test
    void un_plafond_absent_ne_restreint_pas() {
        Powers unlimited = powers(Set.of("AUTO-PART-GN"), null, null, 3, true, true, null);
        Powers capped = powers(Set.of("AUTO-PART-GN"), "1000", "5", 0, true, true, "10");

        Powers effective = unlimited.restrict(capped);

        assertThat(effective.maxSumInsured()).isEqualByComparingTo("1000");
        assertThat(effective.maxDiscountPercent()).isEqualByComparingTo("5");
        assertThat(effective.maxClaimPayment()).isEqualByComparingTo("10");
        assertThat(unlimited.restrict(unlimited).maxSumInsured()).isNull();
    }

    @Test
    void les_pouvoirs_booleens_se_combinent_par_et() {
        Powers issueOnly = powers(Set.of(), null, null, 0, true, false, null);
        Powers cancelOnly = powers(Set.of(), null, null, 0, false, true, null);

        Powers effective = issueOnly.restrict(cancelOnly);

        assertThat(effective.canIssue()).isFalse();
        assertThat(effective.canCancel()).isFalse();
        assertThat(issueOnly.restrict(issueOnly).canIssue()).isTrue();
    }
}
