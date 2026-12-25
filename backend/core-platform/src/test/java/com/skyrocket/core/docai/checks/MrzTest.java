package com.skyrocket.core.docai.checks;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.LocalDate;
import java.util.List;
import org.junit.jupiter.api.Test;

/** Spécimens du document OACI 9303. */
class MrzTest {

    private static final String TD3_1 = "P<UTOERIKSSON<<ANNA<MARIA<<<<<<<<<<<<<<<<<<<";
    private static final String TD3_2 = "L898902C36UTO7408122F1204159ZE184226B<<<<<10";

    @Test
    void chiffre_de_controle() {
        assertThat(Mrz.checkDigit("L898902C3")).isEqualTo(6);
        assertThat(Mrz.checkDigit("740812")).isEqualTo(2);
        assertThat(Mrz.checkDigit("120415")).isEqualTo(9);
        assertThat(Mrz.checkDigit("ZE184226B<<<<<")).isEqualTo(1);
    }

    @Test
    void lit_un_passeport_td3() {
        MrzResult mrz = Mrz.read(List.of(TD3_1, TD3_2));

        assertThat(mrz.valid()).isTrue();
        assertThat(mrz.documentNumber()).isEqualTo("L898902C3");
        assertThat(mrz.birthDate()).isEqualTo(LocalDate.of(1974, 8, 12));
        assertThat(mrz.expiryDate()).isEqualTo(LocalDate.of(2012, 4, 15));
        assertThat(mrz.surname()).isEqualTo("ERIKSSON");
        assertThat(mrz.givenNames()).isEqualTo("ANNA MARIA");
    }

    @Test
    void lit_une_carte_td1() {
        MrzResult mrz = Mrz.read(List.of("I<UTOD231458907<<<<<<<<<<<<<<<", "7408122F1204159UTO<<<<<<<<<<<6",
                "ERIKSSON<<ANNA<MARIA<<<<<<<<<<"));

        assertThat(mrz.valid()).isTrue();
        assertThat(mrz.documentNumber()).isEqualTo("D23145890");
        assertThat(mrz.birthDate()).isEqualTo(LocalDate.of(1974, 8, 12));
        assertThat(mrz.surname()).isEqualTo("ERIKSSON");
    }

    @Test
    void un_chiffre_altere_invalide_la_bande() {
        String altered = TD3_2.replace("7408122F", "7408123F");

        assertThat(Mrz.read(List.of(TD3_1, altered)).valid()).isFalse();
    }

    @Test
    void un_autre_format_est_refuse() {
        assertThatThrownBy(() -> Mrz.read(List.of("ABC"))).isInstanceOf(IllegalArgumentException.class);
    }
}
