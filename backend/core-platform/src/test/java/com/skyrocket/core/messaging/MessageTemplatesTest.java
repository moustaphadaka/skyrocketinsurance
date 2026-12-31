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
                "DOCUMENT_REJECTED", "PAYMENT_CONFIRMED", "POLICY_ISSUED", "PORTAL_SIGN_IN_CODE", "PREMIUM_DUE_SOON",
                "PREMIUM_OVERDUE", "FORMAL_NOTICE", "POLICY_SUSPENDED_UNPAID", "QUOTE_ACCEPTED_ON_BEHALF");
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

    @Test
    void les_relances_se_rendent_en_francais_et_en_anglais() {
        Map<String, String> due = Map.of("policy", "CTR-2027-000012", "instalment", "2/4", "amount", "41 250",
                "currency", "GNF", "due", "10/04/2027", "invoice", "QUI-2027-000031");

        assertThat(templates.render("PREMIUM_DUE_SOON", "fr", due)).isEqualTo(
                "SkyRocket : l'échéance 2/4 de votre contrat CTR-2027-000012, 41 250 GNF, est à payer au plus tard"
                        + " le 10/04/2027 (quittance QUI-2027-000031).");
        assertThat(templates.render("PREMIUM_DUE_SOON", "en", due)).isEqualTo(
                "SkyRocket: instalment 2/4 of your policy CTR-2027-000012, 41 250 GNF, is due by 10/04/2027"
                        + " (invoice QUI-2027-000031).");
        assertThat(templates.render("PREMIUM_OVERDUE", "fr", due)).isEqualTo(
                "SkyRocket : l'échéance 2/4 de votre contrat CTR-2027-000012, 41 250 GNF, était à payer le"
                        + " 10/04/2027 et reste impayée (quittance QUI-2027-000031). Payez-la pour garder votre"
                        + " garantie.");
        assertThat(templates.render("PREMIUM_OVERDUE", "en", due)).isEqualTo(
                "SkyRocket: instalment 2/4 of your policy CTR-2027-000012, 41 250 GNF, was due on 10/04/2027 and is"
                        + " still unpaid (invoice QUI-2027-000031). Pay it to keep your cover.");
        assertThat(templates.template("PREMIUM_DUE_SOON").sensitive()).isFalse();
        assertThat(templates.template("PREMIUM_OVERDUE").whatsapp().parameters())
                .containsExactly("policy", "instalment", "amount", "currency", "due", "invoice");
    }

    @Test
    void la_mise_en_demeure_et_la_suspension_se_rendent_en_francais_et_en_anglais() {
        Map<String, String> notice = Map.of("policy", "CTR-2027-000012", "instalment", "2/4", "amount", "41 250",
                "currency", "GNF", "due", "10/04/2027", "invoice", "QUI-2027-000031", "suspension", "20/05/2027");
        Map<String, String> suspended = Map.of("policy", "CTR-2027-000012", "invoice", "QUI-2027-000031",
                "suspended", "20/05/2027", "cancellation", "30/05/2027");

        assertThat(templates.render("FORMAL_NOTICE", "fr", notice)).isEqualTo(
                "SkyRocket : mise en demeure. L'échéance 2/4 de votre contrat CTR-2027-000012, 41 250 GNF, due le"
                        + " 10/04/2027, reste impayée (quittance QUI-2027-000031). Sans paiement, votre garantie sera"
                        + " suspendue le 20/05/2027.");
        assertThat(templates.render("FORMAL_NOTICE", "en", notice)).isEqualTo(
                "SkyRocket: formal notice. Instalment 2/4 of your policy CTR-2027-000012, 41 250 GNF, due on"
                        + " 10/04/2027, is still unpaid (invoice QUI-2027-000031). Without payment, your cover will be"
                        + " suspended on 20/05/2027.");
        assertThat(templates.render("POLICY_SUSPENDED_UNPAID", "fr", suspended)).isEqualTo(
                "SkyRocket : la garantie de votre contrat CTR-2027-000012 est suspendue depuis le 20/05/2027 pour"
                        + " prime impayée (quittance QUI-2027-000031). Payez-la pour la remettre en vigueur le"
                        + " lendemain ; sans paiement, le contrat sera résilié le 30/05/2027.");
        assertThat(templates.render("POLICY_SUSPENDED_UNPAID", "en", suspended)).isEqualTo(
                "SkyRocket: cover under your policy CTR-2027-000012 is suspended from 20/05/2027 for unpaid premium"
                        + " (invoice QUI-2027-000031). Pay it to reinstate cover the next day; without payment, the"
                        + " policy will be cancelled on 30/05/2027.");
        assertThat(templates.template("FORMAL_NOTICE").whatsapp().parameters())
                .containsExactly("policy", "instalment", "amount", "currency", "due", "invoice", "suspension");
        assertThat(templates.template("POLICY_SUSPENDED_UNPAID").whatsapp().parameters())
                .containsExactly("policy", "invoice", "suspended", "cancellation");
    }
}
