package com.skyrocket.core.product;

import static com.skyrocket.core.support.TestUsers.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.skyrocket.core.product.studio.Fixtures;
import com.skyrocket.core.product.studio.PublishedProducts;
import com.skyrocket.core.support.IntegrationTest;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.web.servlet.MockMvc;

/** {@code getProductOffer} : offre de vente d'une version publiée du catalogue, réservée aux rôles de vente. */
class ProductOfferApiTest extends IntegrationTest {

    static final String VERSION = "/api/v1/catalog/products/AUTO-PART-GN/versions/0.1";
    static final String OFFER = VERSION + "/offer";

    @Autowired
    MockMvc mvc;

    UUID tenant;

    @BeforeEach
    void publishedAuto() {
        tenant = PublishedProducts.newTenant();
        PublishedProducts.auto(tenant);
    }

    @Test
    void l_offre_publiee_expose_son_questionnaire() throws Exception {
        mvc.perform(get(OFFER).with(user("agent", tenant, "UNDERWRITER")))
                .andExpect(jsonPath("$.questionnaire").doesNotExist());
        UUID other = PublishedProducts.newTenant();
        PublishedProducts.auto(other, "PUBLISHED", Fixtures.withQuestionnaire(Fixtures.autoParticulierWithPricing()));

        mvc.perform(get(OFFER).with(user("agent", other, "UNDERWRITER")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.questionnaire.steps[0].code").value("BESOIN"))
                .andExpect(jsonPath("$.questionnaire.steps[0].title").value("Votre besoin"))
                .andExpect(jsonPath("$.questionnaire.steps[0].purpose").value("NEED"))
                .andExpect(jsonPath("$.questionnaire.questions[1].code").value("puissanceFiscale"))
                .andExpect(jsonPath("$.questionnaire.questions[1].type").value("NUMBER"))
                .andExpect(jsonPath("$.questionnaire.questions[1].variable").value("puissanceFiscale"))
                .andExpect(jsonPath("$.questionnaire.questions[1].minimum").value("1"))
                .andExpect(jsonPath("$.questionnaire.questions[1].maximum").value("50"))
                .andExpect(jsonPath("$.questionnaire.questions[1].required").value(true))
                .andExpect(jsonPath("$.questionnaire.questions[1].contractual").value(true))
                .andExpect(jsonPath("$.questionnaire.questions[2].options[1].value").value("DIESEL"))
                .andExpect(jsonPath("$.questionnaire.questions[2].options[1].label").value("Gazole"))
                .andExpect(jsonPath("$.questionnaire.questions[4].help").value("Dispositif homologué par l'assureur."))
                .andExpect(jsonPath("$.questionnaire.questions[5].maxLength").value(100))
                .andExpect(jsonPath("$.questionnaire.questions[5].showIf[0].question").value("antivol"))
                .andExpect(jsonPath("$.questionnaire.questions[5].showIf[0].values[0]").value(true))
                .andExpect(jsonPath("$.questionnaire.questions[6].showIf[0].minimum").value("50000000"))
                .andExpect(jsonPath("$.questionnaire.questions[0].variable").doesNotExist())
                .andExpect(jsonPath("$.questionnaire.questions[0].help").doesNotExist());

        mvc.perform(get(OFFER).header("Accept-Language", "en").with(user("agent", other, "UNDERWRITER")))
                .andExpect(jsonPath("$.questionnaire.steps[0].title").value("Your needs"))
                .andExpect(jsonPath("$.questionnaire.questions[2].options[1].label").value("Diesel"));
    }

    @Test
    void lire_l_offre_rend_200_pour_un_souscripteur_et_403_pour_un_concepteur() throws Exception {
        mvc.perform(get(OFFER).with(user("agent", tenant, "UNDERWRITER")))
                .andExpect(status().isOk())
                .andExpect(header().string("Content-Language", "fr"))
                .andExpect(jsonPath("$.productCode").value("AUTO-PART-GN"))
                .andExpect(jsonPath("$.productName").value("Auto Particulier Guinée"))
                .andExpect(jsonPath("$.versionNumber").value("0.1"))
                .andExpect(jsonPath("$.jurisdiction").value("GN"))
                .andExpect(jsonPath("$.currency").value("GNF"))
                .andExpect(jsonPath("$.plans[1].code").value("TIERS_PLUS"))
                .andExpect(jsonPath("$.plans[1].name").value("Tiers Plus"))
                .andExpect(jsonPath("$.plans[1].coverages[3].code").value("VOL"))
                .andExpect(jsonPath("$.plans[1].coverages[3].name").value("Vol"))
                .andExpect(jsonPath("$.plans[1].coverages[3].included").value(false))
                .andExpect(jsonPath("$.plans[1].coverages[0].mandatoryByLaw").value(true))
                .andExpect(jsonPath("$.variables[0].code").value("puissanceFiscale"))
                .andExpect(jsonPath("$.variables[0].label").value("Puissance fiscale"))
                .andExpect(jsonPath("$.variables[0].type").value("NUMBER"))
                .andExpect(jsonPath("$.variables[0].minimum").value("1"))
                .andExpect(jsonPath("$.variables[0].maximum").value("50"))
                .andExpect(jsonPath("$.variables[0].adjustment").value(false))
                .andExpect(jsonPath("$.variables[1].values[1]").value("DIESEL"))
                .andExpect(jsonPath("$._links.self.href").value(OFFER))
                .andExpect(jsonPath("$._links.version.href").value(VERSION));

        mvc.perform(get(OFFER).header("Accept-Language", "en").with(user("courtier", tenant, "BROKER")))
                .andExpect(status().isOk())
                .andExpect(header().string("Content-Language", "en"))
                .andExpect(jsonPath("$.productName").value("Private Car Guinea"));

        mvc.perform(get(OFFER).with(user("dt", tenant, "PRODUCT_DESIGNER")))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("ACCESS_DENIED"));

        PublishedProducts.setStatus(tenant, "SUSPENDED");
        mvc.perform(get(OFFER).with(user("agent", tenant, "UNDERWRITER")))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("PRODUCT_NOT_SELLABLE"));
    }
}
