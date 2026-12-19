package com.skyrocket.core.product.studio.pricing;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;

import com.skyrocket.core.product.studio.definition.VariableType;
import org.junit.jupiter.api.Test;

class CellConditionTest {

    static CellCondition number(String cell) {
        return CellCondition.parse(cell, VariableType.NUMBER);
    }

    static CellCondition.SyntaxError invalid(String cell, VariableType type) {
        return catchThrowableOfType(CellCondition.SyntaxError.class, () -> CellCondition.parse(cell, type));
    }

    @Test
    void un_tiret_accepte_toute_valeur() {
        assertThat(CellCondition.parse("-", VariableType.TEXT).matches("DIESEL")).isTrue();
        assertThat(number(" - ").matches(12.0)).isTrue();
        assertThat(CellCondition.parse("-", VariableType.BOOLEAN).matches(false)).isTrue();
    }

    @Test
    void une_valeur_seule_est_une_egalite() {
        CellCondition essence = CellCondition.parse("ESSENCE", VariableType.TEXT);
        assertThat(essence.matches("ESSENCE")).isTrue();
        assertThat(essence.matches("DIESEL")).isFalse();
        assertThat(number("7").matches(7.0)).isTrue();
        assertThat(number("7").matches(7.5)).isFalse();
        assertThat(CellCondition.parse("true", VariableType.BOOLEAN).matches(true)).isTrue();
        assertThat(CellCondition.parse("true", VariableType.BOOLEAN).matches(false)).isFalse();
    }

    @Test
    void une_liste_accepte_chacune_de_ses_valeurs() {
        CellCondition fuels = CellCondition.parse("ESSENCE, DIESEL", VariableType.TEXT);
        assertThat(fuels.matches("ESSENCE")).isTrue();
        assertThat(fuels.matches("DIESEL")).isTrue();
        assertThat(fuels.matches("GPL")).isFalse();
        assertThat(fuels.literals()).containsExactly("ESSENCE", "DIESEL");
    }

    @Test
    void les_comparaisons_portent_sur_les_nombres() {
        assertThat(number("< 5").matches(4.99)).isTrue();
        assertThat(number("< 5").matches(5.0)).isFalse();
        assertThat(number("<= 5").matches(5.0)).isTrue();
        assertThat(number("> 5").matches(5.0)).isFalse();
        assertThat(number(">= 5").matches(5.0)).isTrue();
        assertThat(number(">=5").matches(4.0)).isFalse();
    }

    @Test
    void un_intervalle_dit_quelles_bornes_il_inclut() {
        CellCondition semiOpen = number("[1..5[");
        assertThat(semiOpen.matches(1.0)).isTrue();
        assertThat(semiOpen.matches(4.99)).isTrue();
        assertThat(semiOpen.matches(5.0)).isFalse();
        CellCondition leftOpen = number("]1..5]");
        assertThat(leftOpen.matches(1.0)).isFalse();
        assertThat(leftOpen.matches(5.0)).isTrue();
        assertThat(number("[0.5 .. 2.5]").matches(2.5)).isTrue();
        assertThat(number("]1..5[").matches(1.0)).isFalse();
    }

    @Test
    void les_cellules_illisibles_sont_refusees_avec_un_message_bilingue() {
        assertThat(invalid("[5..1]", VariableType.NUMBER).message().in("fr")).contains("borne");
        assertThat(invalid("[1..", VariableType.NUMBER).message().in("en")).contains("[1..5[");
        assertThat(invalid("abc", VariableType.NUMBER).message().in("fr")).contains("Nombre attendu");
        assertThat(invalid("abc", VariableType.NUMBER).message().in("en")).contains("Number expected");
        assertThat(invalid("< 5", VariableType.TEXT)).isNotNull();
        assertThat(invalid("oui", VariableType.BOOLEAN)).isNotNull();
        assertThat(invalid("", VariableType.TEXT).message().in("fr")).contains("-");
        assertThat(invalid("[2..2[", VariableType.NUMBER)).isNotNull();
    }
}
