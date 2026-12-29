package com.skyrocket.core.policy;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import org.junit.jupiter.api.Test;

class AnnulmentReasonTest {

    @Test
    void remboursement_ttc_pour_erreur_et_nul_pour_nullite() {
        BigDecimal total = new BigDecimal("412700");

        assertThat(AnnulmentReason.ISSUANCE_ERROR.refund(total)).isEqualByComparingTo("412700");
        assertThat(AnnulmentReason.NULLITY.refund(total)).isEqualByComparingTo("0");
        assertThat(AnnulmentReason.NULLITY.refund(total).scale()).isEqualTo(total.scale());
    }

    @Test
    void la_nullite_releve_de_l_assureur() {
        assertThat(AnnulmentReason.NULLITY.insurerInitiated()).isTrue();
        assertThat(AnnulmentReason.ISSUANCE_ERROR.insurerInitiated()).isFalse();
    }

    @Test
    void motifs_et_documents_du_duplicata() {
        assertThat(DuplicateReason.values()).extracting(Enum::name).containsExactly("LOST", "STOLEN", "DAMAGED");
        assertThat(DuplicateDocument.values()).extracting(Enum::name).containsExactly("ATTESTATION", "POLICY_SCHEDULE");
    }
}
