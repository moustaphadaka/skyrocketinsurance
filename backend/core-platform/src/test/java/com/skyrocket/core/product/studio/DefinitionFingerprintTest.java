package com.skyrocket.core.product.studio;

import static com.skyrocket.core.product.studio.Fixtures.JSON;
import static com.skyrocket.core.product.studio.Fixtures.autoParticulier;
import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import tools.jackson.databind.node.ObjectNode;

class DefinitionFingerprintTest {

    @Test
    void l_empreinte_est_un_sha256_hexadecimal() {
        assertThat(DefinitionFingerprint.of("AUTO-PART-GN", "1.0", autoParticulier())).matches("[0-9a-f]{64}");
    }

    @Test
    void l_ordre_des_cles_ne_change_pas_l_empreinte() {
        var a = JSON.readTree("{\"name\": {\"fr\": \"Auto\", \"en\": \"Car\"}, \"coverages\": [], \"plans\": []}");
        var b = JSON.readTree("{\"plans\": [], \"coverages\": [], \"name\": {\"en\": \"Car\", \"fr\": \"Auto\"}}");

        assertThat(DefinitionFingerprint.of("AUTO-PART-GN", "1.0", a))
                .isEqualTo(DefinitionFingerprint.of("AUTO-PART-GN", "1.0", b));
    }

    @Test
    void un_libelle_le_code_ou_le_numero_changent_l_empreinte() {
        String reference = DefinitionFingerprint.of("AUTO-PART-GN", "1.0", autoParticulier());
        ObjectNode renamed = autoParticulier();
        ((ObjectNode) renamed.get("plans").get(0).get("name")).put("en", "Third-party");

        assertThat(DefinitionFingerprint.of("AUTO-PART-GN", "1.0", renamed)).isNotEqualTo(reference);
        assertThat(DefinitionFingerprint.of("AUTO-PART-GN", "1.1", autoParticulier())).isNotEqualTo(reference);
        assertThat(DefinitionFingerprint.of("AUTO-PRO-GN", "1.0", autoParticulier())).isNotEqualTo(reference);
    }
}
