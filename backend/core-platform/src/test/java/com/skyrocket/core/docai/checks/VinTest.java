package com.skyrocket.core.docai.checks;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class VinTest {

    @Test
    void structure_du_numero_de_chassis() {
        assertThat(Vin.structureValid("VF1RFB00X56789012")).isTrue();
        assertThat(Vin.structureValid("vf1rfb00x56789012")).isTrue();
        assertThat(Vin.structureValid("VF1RFB00O56789012")).isFalse();
        assertThat(Vin.structureValid("VF1RFB00X5678901")).isFalse();
        assertThat(Vin.structureValid(null)).isFalse();
    }
}
