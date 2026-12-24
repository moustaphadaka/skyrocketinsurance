package com.skyrocket.core.evidence.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.skyrocket.kernel.error.BusinessException;
import com.skyrocket.kernel.error.ErrorCode;
import org.junit.jupiter.api.Test;

class EvidenceSealTest {

    static final String TEST_KEY = "MC4CAQAwBQYDK2VwBCIEIBxAyyWhTtOhkDrDrX0+GoirOj3w+R/8betRYxvHLh27";

    @Test
    void sans_cle_le_cachet_est_indisponible() {
        EvidenceSeal seal = new EvidenceSeal("");

        assertThatThrownBy(() -> seal.sign("a".repeat(64)))
                .isInstanceOfSatisfying(BusinessException.class,
                        refused -> assertThat(refused.code()).isEqualTo(ErrorCode.EVIDENCE_SEAL_UNAVAILABLE));
    }

    @Test
    void un_cachet_se_verifie_et_un_autre_texte_ne_passe_pas() {
        EvidenceSeal seal = new EvidenceSeal(TEST_KEY);
        String signature = seal.sign("a".repeat(64));

        assertThat(seal.verify("a".repeat(64), signature)).isTrue();
        assertThat(seal.verify("b".repeat(64), signature)).isFalse();
        assertThat(seal.keyId()).matches("[0-9a-f]{16}");
    }
}
