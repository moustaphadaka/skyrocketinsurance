package com.skyrocket.core.billing;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.LocalDate;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

/** Relances d'une échéance (§5.7) : la plus récente qui est due, une seule fois, sans rattrapage. */
class ReminderScheduleTest {

    private static final LocalDate DUE = LocalDate.of(2027, 4, 15);
    private static final List<Integer> OFFSETS = List.of(-30, -7, -1, 1);

    @Test
    void rien_avant_trente_jours() {
        assertThat(ReminderSchedule.next(DUE, LocalDate.of(2027, 3, 15), OFFSETS, Set.of())).isEmpty();
    }

    @Test
    void j_moins_trente_le_16_mars() {
        assertThat(ReminderSchedule.next(DUE, LocalDate.of(2027, 3, 16), OFFSETS, Set.of())).hasValue(-30);
    }

    @Test
    void j_moins_sept_manque_puis_rattrape_a_j_moins_cinq() {
        assertThat(ReminderSchedule.next(DUE, LocalDate.of(2027, 4, 10), OFFSETS, Set.of(-30))).hasValue(-7);
    }

    @Test
    void une_relance_plus_ancienne_n_est_pas_rattrapee() {
        assertThat(ReminderSchedule.next(DUE, LocalDate.of(2027, 4, 14), OFFSETS, Set.of())).hasValue(-1);
    }

    @Test
    void une_relance_deja_faite_ne_repart_pas() {
        assertThat(ReminderSchedule.next(DUE, LocalDate.of(2027, 4, 14), OFFSETS, Set.of(-30, -1))).isEmpty();
    }

    @Test
    void rien_si_une_relance_plus_recente_est_faite() {
        assertThat(ReminderSchedule.next(DUE, LocalDate.of(2027, 4, 10), OFFSETS, Set.of(1))).isEmpty();
    }

    @Test
    void j_plus_un_le_16_avril() {
        assertThat(ReminderSchedule.next(DUE, LocalDate.of(2027, 4, 16), OFFSETS, Set.of(-30, -7, -1))).hasValue(1);
        assertThat(ReminderSchedule.next(DUE, LocalDate.of(2027, 6, 1), OFFSETS, Set.of(1))).isEmpty();
    }

    @Test
    void parse_trie_et_ignore_les_doublons() {
        assertThat(ReminderSchedule.parse("1,-7,-30,-1,-7")).containsExactly(-30, -7, -1, 1);
        assertThat(ReminderSchedule.parse(" -30 , 1 ")).containsExactly(-30, 1);
    }

    @Test
    void parse_refuse_zero_et_le_texte() {
        assertThatThrownBy(() -> ReminderSchedule.parse("-7,0,1")).isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("0");
        assertThatThrownBy(() -> ReminderSchedule.parse("-7,J+1")).isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("J+1");
    }
}
