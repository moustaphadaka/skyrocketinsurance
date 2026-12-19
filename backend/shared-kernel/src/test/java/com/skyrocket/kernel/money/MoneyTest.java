package com.skyrocket.kernel.money;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import org.junit.jupiter.api.Test;

class MoneyTest {

    @Test
    void additionne_deux_montants_de_meme_devise() {
        Money total = Money.of("1450000", CurrencyCode.GNF).plus(Money.of("235000", CurrencyCode.GNF));

        assertThat(total.amountAsString()).isEqualTo("1685000");
        assertThat(total.currency()).isEqualTo(CurrencyCode.GNF);
    }

    @Test
    void refuse_de_melanger_deux_devises() {
        Money gnf = Money.of("1000", CurrencyCode.GNF);
        Money xof = Money.of("1000", CurrencyCode.XOF);

        assertThatThrownBy(() -> gnf.plus(xof))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("GNF")
                .hasMessageContaining("XOF");
        assertThatThrownBy(() -> gnf.minus(xof)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void soustrait_et_multiplie() {
        Money net = Money.of("1685000", CurrencyCode.GNF).minus(Money.of("210000", CurrencyCode.GNF));
        Money taxe = Money.of("1450000", CurrencyCode.GNF).times(new BigDecimal("0.145"));

        assertThat(net.amountAsString()).isEqualTo("1475000");
        assertThat(taxe.amountAsString()).isEqualTo("210250");
    }

    @Test
    void ecrit_le_montant_sans_exposant_ni_zero_superflu() {
        assertThat(Money.of("1450000.0000", CurrencyCode.GNF).amountAsString()).isEqualTo("1450000");
        assertThat(Money.of("12.50", CurrencyCode.USD).amountAsString()).isEqualTo("12.5");
        assertThat(Money.of("0", CurrencyCode.XOF).amountAsString()).isEqualTo("0");
    }

    @Test
    void arrondit_selon_une_regle() {
        Money total = Money.of("1685049", CurrencyCode.GNF).round(RoundingRule.GNF_INVOICE_TOTAL);

        assertThat(total).isEqualTo(Money.of("1685000", CurrencyCode.GNF));
    }

    @Test
    void deux_montants_egaux_a_echelle_differente_sont_egaux() {
        assertThat(Money.of("1000.00", CurrencyCode.GNF)).isEqualTo(Money.of("1000", CurrencyCode.GNF));
        assertThat(Money.of("1000.00", CurrencyCode.GNF).hashCode())
                .isEqualTo(Money.of("1000", CurrencyCode.GNF).hashCode());
    }

    @Test
    void refuse_un_montant_ou_une_devise_absents() {
        assertThatThrownBy(() -> new Money(null, CurrencyCode.GNF)).isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> new Money(BigDecimal.ONE, null)).isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> Money.of("abc", CurrencyCode.GNF)).isInstanceOf(NumberFormatException.class);
    }
}
