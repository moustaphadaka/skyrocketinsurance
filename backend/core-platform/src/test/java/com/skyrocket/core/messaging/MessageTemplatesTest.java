package com.skyrocket.core.messaging;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Map;
import org.junit.jupiter.api.Test;

/** Modèles bilingues versionnés des messages au client. */
class MessageTemplatesTest {

    private final MessageTemplates templates = MessageTemplates.load();

    private static final Map<String, String> CODE = Map.of("code", "482913", "reference", "DEV-2026-000042",
            "total", "165 000", "currency", "GNF", "minutes", "10");

    @Test
    void rend_le_modele_dans_la_langue_du_client() {
        assertThat(templates.render("QUOTE_ACCEPTANCE_CODE", "fr", CODE)).isEqualTo(
                "SkyRocket : votre code 482913 vaut acceptation du devis DEV-2026-000042 (prime TTC 165 000 GNF)."
                        + " Valable 10 min. Ne le donnez que pour accepter ce devis.");
        assertThat(templates.render("QUOTE_ACCEPTANCE_CODE", "en", CODE)).isEqualTo(
                "SkyRocket: your code 482913 accepts quote DEV-2026-000042 (total premium 165 000 GNF). Valid 10 min."
                        + " Only share it to accept this quote.");
    }

    @Test
    void une_langue_inconnue_retombe_sur_le_francais() {
        assertThat(templates.render("QUOTE_ACCEPTANCE_CODE", "pul", CODE))
                .isEqualTo(templates.render("QUOTE_ACCEPTANCE_CODE", "fr", CODE));
        assertThat(templates.render("QUOTE_ACCEPTANCE_CODE", null, CODE))
                .isEqualTo(templates.render("QUOTE_ACCEPTANCE_CODE", "fr", CODE));
        assertThat(templates.language("pul")).isEqualTo("fr");
        assertThat(templates.language("en")).isEqualTo("en");
    }

    @Test
    void un_parametre_manquant_est_refuse() {
        assertThatThrownBy(() -> templates.render("QUOTE_ACCEPTANCE_CODE", "fr", Map.of("code", "482913")))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("reference");
        assertThatThrownBy(() -> templates.render("INCONNU", "fr", Map.of()))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("INCONNU");
    }

    @Test
    void chaque_modele_existe_en_version_1_dans_les_deux_langues_et_pour_whatsapp() {
        assertThat(templates.codes()).containsExactlyInAnyOrder("QUOTE_ACCEPTANCE_CODE", "QUOTE_ISSUED",
                "DOCUMENT_REJECTED", "PAYMENT_CONFIRMED", "POLICY_ISSUED", "PORTAL_SIGN_IN_CODE");
        for (String code : templates.codes()) {
            MessageTemplates.Template template = templates.template(code);
            assertThat(template.version()).as(code).isEqualTo(1);
            assertThat(template.text()).as(code).containsOnlyKeys("fr", "en");
            assertThat(template.whatsapp().name()).as(code).matches("[a-z0-9_]+");
            assertThat(template.parameters()).as(code).containsAll(template.whatsapp().parameters());
        }
        assertThat(templates.template("QUOTE_ACCEPTANCE_CODE").sensitive()).isTrue();
        assertThat(templates.template("QUOTE_ACCEPTANCE_CODE").whatsapp().copyCode()).isEqualTo("code");
        assertThat(templates.template("PORTAL_SIGN_IN_CODE").sensitive()).isTrue();
        assertThat(templates.template("PORTAL_SIGN_IN_CODE").whatsapp().copyCode()).isEqualTo("code");
        assertThat(templates.template("POLICY_ISSUED").sensitive()).isFalse();
    }
}
