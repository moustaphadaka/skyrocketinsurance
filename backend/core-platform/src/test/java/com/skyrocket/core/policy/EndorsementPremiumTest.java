package com.skyrocket.core.policy;

import static org.assertj.core.api.Assertions.assertThat;

import com.skyrocket.core.product.SalePrice.SaleInvoice;
import com.skyrocket.core.product.SalePrice.SaleTax;
import com.skyrocket.kernel.money.RoundingRule;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class EndorsementPremiumTest {

    private static final LocalDate START = LocalDate.of(2027, 1, 1);
    private static final LocalDate ENDS_ON = LocalDate.of(2027, 12, 31);
    /** Jour 92 du terme : il reste 274 jours sur 365. */
    private static final LocalDate DAY_92 = LocalDate.of(2027, 4, 2);

    @Test
    void le_prorata_de_la_difference_est_arrondi_a_la_centaine() {
        EndorsementPremium.Lines lines = EndorsementPremium.prorata(invoice(300_000, 30_000), invoice(360_000, 36_000),
                START, ENDS_ON, DAY_92, RoundingRule.GNF_INVOICE_TOTAL);

        assertThat(lines.netPremium()).isEqualByComparingTo("45041");
        assertThat(lines.taxes()).isEqualByComparingTo("4504");
        assertThat(lines.rounding()).isEqualByComparingTo("-45");
        assertThat(lines.total()).isEqualByComparingTo("49500");
        assertThat(lines.total().scale()).isZero();
    }

    @Test
    void une_formule_moins_chere_donne_une_difference_negative() {
        EndorsementPremium.Lines lines = EndorsementPremium.prorata(invoice(360_000, 36_000), invoice(300_000, 30_000),
                START, ENDS_ON, DAY_92, RoundingRule.GNF_INVOICE_TOTAL);

        assertThat(lines.netPremium()).isEqualByComparingTo("-45041");
        assertThat(lines.taxes()).isEqualByComparingTo("-4504");
        assertThat(lines.rounding()).isEqualByComparingTo("45");
        assertThat(lines.total()).isEqualByComparingTo("-49500");
    }

    @Test
    void au_dernier_jour_couvert_il_reste_un_jour() {
        EndorsementPremium.Lines lines = EndorsementPremium.prorata(invoice(300_000, 0), invoice(665_000, 0), START,
                ENDS_ON, ENDS_ON, null);

        assertThat(lines.netPremium()).isEqualByComparingTo("1000");
        assertThat(lines.taxes()).isEqualByComparingTo("0");
        assertThat(lines.rounding()).isEqualByComparingTo("0");
        assertThat(lines.total()).isEqualByComparingTo("1000");
    }

    @Test
    void sans_difference_le_total_est_nul() {
        EndorsementPremium.Lines lines = EndorsementPremium.prorata(invoice(300_000, 30_000), invoice(300_000, 30_000),
                START, ENDS_ON, DAY_92, RoundingRule.GNF_INVOICE_TOTAL);

        assertThat(lines.total().signum()).isZero();
        assertThat(lines.netPremium().signum()).isZero();
    }

    private static SaleInvoice invoice(long net, long taxes) {
        BigDecimal netPremium = BigDecimal.valueOf(net);
        List<SaleTax> lines = taxes == 0 ? List.of() : List.of(new SaleTax("TVA", Map.of("fr", "Taxe", "en", "Tax"),
                new BigDecimal("0.10"), netPremium, BigDecimal.valueOf(taxes)));
        BigDecimal total = netPremium.add(BigDecimal.valueOf(taxes));
        return new SaleInvoice(netPremium, BigDecimal.ZERO, lines, BigDecimal.ZERO, total);
    }
}
