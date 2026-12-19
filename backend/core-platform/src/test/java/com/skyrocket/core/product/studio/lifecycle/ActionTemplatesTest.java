package com.skyrocket.core.product.studio.lifecycle;

import static org.assertj.core.api.Assertions.assertThat;

import com.skyrocket.core.common.security.Actor;
import com.skyrocket.core.common.web.HalFormsTemplate;
import com.skyrocket.core.common.web.HalFormsTemplate.Property;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

class ActionTemplatesTest {

    static final String HREF = "/api/v1/product-studio/products/AUTO-PART-GN/versions/1.0";

    static Map<String, HalFormsTemplate> templates(VersionStatus status, Actor actor, String language) {
        VersionState state = LifecyclePolicyTest.state(status, true);
        return ActionTemplates.forAllowed(LifecyclePolicy.decideAll(state, actor), HREF, language);
    }

    @Test
    void la_conception_d_un_brouillon_valide_offre_la_modification_et_la_soumission() {
        Map<String, HalFormsTemplate> templates =
                templates(VersionStatus.DRAFT, LifecyclePolicyTest.ACTORS.get("DT"), "fr");

        assertThat(templates).containsOnlyKeys("updateDefinition", "submit");
        HalFormsTemplate update = templates.get("updateDefinition");
        assertThat(update.method()).isEqualTo("PUT");
        assertThat(update.target()).isEqualTo(HREF + "/definition");
        assertThat(update.title()).isEqualTo("Modifier la définition");
        assertThat(update.properties()).containsExactly(new Property("definition", true, "object", null));
        assertThat(templates.get("submit").method()).isEqualTo("POST");
        assertThat(templates.get("submit").target()).isEqualTo(HREF + "/submit");
        assertThat(templates.get("submit").properties()).isEmpty();
    }

    @Test
    void la_direction_juridique_vise_demande_des_corrections_ou_rejette() {
        Map<String, HalFormsTemplate> templates =
                templates(VersionStatus.SUBMITTED, LifecyclePolicyTest.ACTORS.get("DJ"), "fr");

        assertThat(templates.keySet()).containsExactly("requestLegalChanges", "approveLegal", "reject");
        assertThat(templates.get("requestLegalChanges").target()).isEqualTo(HREF + "/legal-review/request-changes");
        assertThat(templates.get("requestLegalChanges").properties())
                .containsExactly(new Property("comment", true, "textarea", 2000));
        assertThat(templates.get("approveLegal").properties())
                .containsExactly(new Property("comment", false, "textarea", 2000));
        assertThat(templates.get("reject").properties()).containsExactly(new Property("reason", true, "textarea", 2000));
    }

    @Test
    void publier_demande_la_date_de_debut_de_commercialisation() {
        Map<String, HalFormsTemplate> templates =
                templates(VersionStatus.CARRIER_APPROVED, LifecyclePolicyTest.ACTORS.get("ADM"), "fr");

        assertThat(templates.keySet()).containsExactly("publish");
        assertThat(templates.get("publish").properties())
                .containsExactly(new Property("commercialStart", true, "date", null));
    }

    @Test
    void les_titres_suivent_la_langue() {
        Map<String, HalFormsTemplate> templates =
                templates(VersionStatus.DRAFT, new Actor("sub", "dt", Set.of("PRODUCT_DESIGNER")), "en");

        assertThat(templates.get("updateDefinition").title()).isEqualTo("Edit definition");
        assertThat(templates.get("submit").title()).isEqualTo("Submit for legal review");
    }

    @Test
    void sans_droit_aucun_gabarit() {
        assertThat(templates(VersionStatus.PUBLISHED, LifecyclePolicyTest.ACTORS.get("DJ"), "fr")).isEmpty();
    }
}
