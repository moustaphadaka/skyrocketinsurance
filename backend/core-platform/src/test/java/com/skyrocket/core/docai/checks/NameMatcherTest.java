package com.skyrocket.core.docai.checks;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class NameMatcherTest {

    private final NameMatcher matcher = new NameMatcher(NameVariants.defaults());

    @Test
    void normalise_majuscules_accents_apostrophes_tirets_et_particules() {
        assertThat(NameMatcher.normalize("N'Diaye-Keïta Aïssatou")).isEqualTo("NDIAYE KEITA AISSATOU");
        assertThat(NameMatcher.normalize("Fatou de la Camara")).isEqualTo("FATOU CAMARA");
        assertThat(NameMatcher.normalize("  Mamadou   Diallo ")).isEqualTo("MAMADOU DIALLO");
    }

    @Test
    void l_ordre_des_mots_est_indifferent() {
        NameMatch match = matcher.match("Mamadou DIALLO", "DIALLO MAMADOU");

        assertThat(match.outcome()).isEqualTo(NameMatch.Outcome.MATCH);
        assertThat(match.score()).isEqualTo(1.0);
    }

    @Test
    void les_variantes_du_dictionnaire_concordent() {
        assertThat(matcher.match("Mamadou Diallo", "Mamadu Jallow").outcome()).isEqualTo(NameMatch.Outcome.MATCH);
        assertThat(matcher.match("Aminata Bah", "BA Aminata").outcome()).isEqualTo(NameMatch.Outcome.MATCH);
    }

    @Test
    void un_prenom_supplementaire_sur_la_piece_ne_penalise_pas() {
        assertThat(matcher.match("Mamadou Diallo", "DIALLO Mamadou Aliou").outcome())
                .isEqualTo(NameMatch.Outcome.MATCH);
    }

    @Test
    void un_nom_proche_est_ambigu() {
        assertThat(matcher.match("Mamadou Diallo", "Mariam Diallo").outcome()).isEqualTo(NameMatch.Outcome.AMBIGUOUS);
    }

    @Test
    void un_autre_nom_ne_concorde_pas() {
        assertThat(matcher.match("Mamadou Diallo", "Ibrahima Barry").outcome()).isEqualTo(NameMatch.Outcome.MISMATCH);
    }

    @Test
    void un_nom_vide_ne_concorde_pas() {
        assertThat(matcher.match("Mamadou Diallo", "  ").outcome()).isEqualTo(NameMatch.Outcome.MISMATCH);
    }
}
