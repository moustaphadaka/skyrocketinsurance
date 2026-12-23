package com.skyrocket.core.party;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

/** Numéros de téléphone au format E.164 (§8.5, §10.2). */
class PhoneNumbersTest {

    @Test
    void un_numero_guineen_sans_indicatif_recoit_plus_224() {
        assertThat(PhoneNumbers.normalize("622 12 34 56", "GN")).hasValue("+224622123456");
        assertThat(PhoneNumbers.normalize("622-12-34-56", "GN")).hasValue("+224622123456");
        assertThat(PhoneNumbers.normalize("+224 622 12 34 56", "GN")).hasValue("+224622123456");
    }

    @Test
    void un_numero_international_garde_son_indicatif() {
        assertThat(PhoneNumbers.normalize("00221 77 123 45 67", "GN")).hasValue("+221771234567");
        assertThat(PhoneNumbers.normalize("+33 6 12 34 56 78", "GN")).hasValue("+33612345678");
    }

    @Test
    void un_texte_qui_n_est_pas_un_numero_est_refuse() {
        assertThat(PhoneNumbers.normalize("Mamadou", "GN")).isEmpty();
        assertThat(PhoneNumbers.normalize("12 34", "GN")).isEmpty();
        assertThat(PhoneNumbers.normalize("+1234567890123456", "GN")).isEmpty();
        assertThat(PhoneNumbers.normalize("", "GN")).isEmpty();
        assertThat(PhoneNumbers.normalize(null, "GN")).isEmpty();
    }
}
