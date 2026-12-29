package com.skyrocket.core.attestation;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** État de l'attestation à un instant, avec une annulation immédiate ou programmée (§5.6, ADR-0006). */
class AttestationTest {

    private static final Instant START = Instant.parse("2027-01-15T00:00:00Z");
    private static final LocalDate END = LocalDate.parse("2028-01-14");

    private static Attestation revokedAt(Instant revokedAt) {
        return new Attestation(UUID.randomUUID(), "ATT-2027-000001", UUID.randomUUID(), "POL-2027-000001",
                "Mamadou DIALLO", "RC-1234-A", "Auto Particulier", START, END, "SkyRocket Insurance",
                Instant.parse("2027-01-10T09:00:00Z"), "agent", revokedAt, revokedAt == null ? null : "agent",
                revokedAt == null ? null : "Résiliation", 0);
    }

    @Test
    void une_annulation_programmee_ne_vaut_qu_a_partir_de_son_instant() {
        Attestation attestation = revokedAt(Instant.parse("2027-02-14T00:00:00Z"));

        assertThat(attestation.status(Instant.parse("2027-02-13T23:59:59Z"))).isEqualTo(AttestationStatus.VALID);
        assertThat(attestation.status(Instant.parse("2027-02-14T00:00:00Z"))).isEqualTo(AttestationStatus.REVOKED);
        assertThat(attestation.status(Instant.parse("2027-01-01T00:00:00Z")))
                .isEqualTo(AttestationStatus.NOT_YET_VALID);
        assertThat(attestation.revoked()).isTrue();
    }

    @Test
    void une_annulation_avant_le_debut_rend_l_attestation_annulee() {
        Attestation attestation = revokedAt(Instant.parse("2027-01-05T00:00:00Z"));

        assertThat(attestation.status(Instant.parse("2027-01-06T00:00:00Z"))).isEqualTo(AttestationStatus.REVOKED);
        assertThat(attestation.status(Instant.parse("2027-03-01T00:00:00Z"))).isEqualTo(AttestationStatus.REVOKED);
    }

    @Test
    void sans_annulation_l_etat_suit_la_periode() {
        Attestation attestation = revokedAt(null);

        assertThat(attestation.status(Instant.parse("2027-06-01T00:00:00Z"))).isEqualTo(AttestationStatus.VALID);
        assertThat(attestation.status(Instant.parse("2028-01-15T00:00:00Z"))).isEqualTo(AttestationStatus.EXPIRED);
    }
}
