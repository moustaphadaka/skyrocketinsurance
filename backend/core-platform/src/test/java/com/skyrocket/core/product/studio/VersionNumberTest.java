package com.skyrocket.core.product.studio;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import org.junit.jupiter.api.Test;

class VersionNumberTest {

    @Test
    void lit_et_ecrit_un_numero_majeur_mineur() {
        assertThat(VersionNumber.parse("1.3").toString()).isEqualTo("1.3");
        assertThat(VersionNumber.parse("0.10")).isEqualTo(new VersionNumber(0, 10));
    }

    @Test
    void calcule_les_versions_suivantes() {
        assertThat(VersionNumber.parse("1.3").nextMajor()).hasToString("2.0");
        assertThat(VersionNumber.parse("1.3").nextMinor()).hasToString("1.4");
    }

    @Test
    void ordonne_numeriquement() {
        assertThat(VersionNumber.parse("0.10")).isGreaterThan(VersionNumber.parse("0.9"));
        assertThat(VersionNumber.parse("2.0")).isGreaterThan(VersionNumber.parse("1.99"));
    }

    @Test
    void refuse_les_numeros_mal_formes() {
        for (String invalid : new String[] {"1", "1.0.0", "", "a.b", "01.2", "-1.0", "1.", " 1.0"}) {
            assertThatIllegalArgumentException().as(invalid).isThrownBy(() -> VersionNumber.parse(invalid));
        }
    }
}
