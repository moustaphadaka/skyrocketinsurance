package com.skyrocket.core.docai;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Random;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** Échantillon d'audit des validations automatiques (§7.8) : déterministe par pièce, proportionnel au taux. */
class AuditSamplerTest {

    private static long sampled(double rate) {
        Random random = new Random(42);
        long count = 0;
        for (int i = 0; i < 10_000; i++) {
            if (AuditSampler.sampled(new UUID(random.nextLong(), random.nextLong()), rate)) {
                count++;
            }
        }
        return count;
    }

    @Test
    void l_echantillon_est_deterministe_et_suit_le_taux() {
        UUID piece = UUID.fromString("0194e9d1-0000-7000-8000-0000000000b1");

        assertThat(AuditSampler.sampled(piece, 0.05)).isEqualTo(AuditSampler.sampled(piece, 0.05));
        assertThat(sampled(0)).isZero();
        assertThat(sampled(1)).isEqualTo(10_000);
        assertThat(sampled(0.05)).isBetween(400L, 600L);
        assertThat(sampled(0.02)).isBetween(130L, 270L);
    }
}
