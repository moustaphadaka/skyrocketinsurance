package com.skyrocket.core.referential;

import static org.hamcrest.Matchers.hasSize;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.skyrocket.core.support.IntegrationTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.web.servlet.MockMvc;

class JurisdictionPackApiTest extends IntegrationTest {

    static final String GN = "/api/v1/jurisdiction-packs/GN";

    @Autowired
    MockMvc mvc;

    @Test
    void le_pack_en_vigueur_se_lit_sans_jeton() throws Exception {
        mvc.perform(get(GN))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.jurisdiction").value("GN"))
                .andExpect(jsonPath("$.version").value("2000.1"))
                .andExpect(jsonPath("$.effectiveFrom").value("2000-01-01"))
                .andExpect(jsonPath("$.label.fr").value("Pack Guinée — tests"))
                .andExpect(jsonPath("$.currency").value("GNF"))
                .andExpect(jsonPath("$.invoiceRounding.increment").value("100"))
                .andExpect(jsonPath("$.invoiceRounding.mode").value("HALF_UP"))
                .andExpect(jsonPath("$.languages", hasSize(2)))
                .andExpect(jsonPath("$.taxCategories[0].code").value("AUTO_RC"))
                .andExpect(jsonPath("$.taxes[0].rate").value("0.1"))
                .andExpect(jsonPath("$.taxes[0].includeFees").value(true))
                .andExpect(jsonPath("$.taxes[1].rate").value("0.025"))
                .andExpect(jsonPath("$.taxes[1].categories[0]").value("AUTO_RC"))
                .andExpect(jsonPath("$.policyFees[0].linesOfBusiness[0]").value("AUTOMOBILE"))
                .andExpect(jsonPath("$.policyFees[0].bands[0].upTo").value("100000"))
                .andExpect(jsonPath("$.policyFees[0].bands[0].amount").value("3000"))
                .andExpect(jsonPath("$.policyFees[0].bands[2].upTo").doesNotExist())
                .andExpect(jsonPath("$.motorLiabilityMinimums[0].table.code").value("RC_MIN_AUTO"))
                .andExpect(jsonPath("$.motorLiabilityMinimums[0].table.rows[1].when[0]").value("< 12"))
                .andExpect(jsonPath("$.motorLiabilityMinimums[0].table.rows[1].result").value("60000"))
                .andExpect(jsonPath("$._links.self.href").value(GN));
    }

    @Test
    void le_pack_publie_le_delai_de_declaration_des_sinistres() throws Exception {
        mvc.perform(get(GN))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.claimDeclaration.workingDays").value(5))
                .andExpect(jsonPath("$.claimDeclaration.theftWorkingDays").value(2));
        mvc.perform(get(GN).param("date", "2999-06-01"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.claimDeclaration").doesNotExist());
    }

    @Test
    void le_pack_publie_la_procedure_de_non_paiement() throws Exception {
        mvc.perform(get(GN))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.nonPayment.formalNoticeAfterDays").value(10))
                .andExpect(jsonPath("$.nonPayment.suspensionAfterDays").value(30))
                .andExpect(jsonPath("$.nonPayment.cancellationAfterDays").value(10));
        mvc.perform(get(GN).param("date", "2999-06-01"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.nonPayment").doesNotExist());
    }

    @Test
    void le_pack_expose_ses_plafonds_de_commission() throws Exception {
        mvc.perform(get(GN).param("date", "2999-06-01"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.commissionCaps.length()").value(2))
                .andExpect(jsonPath("$.commissionCaps[0].categories[0]").value("AUTO_RC"))
                .andExpect(jsonPath("$.commissionCaps[0].maxPercent").value("10"))
                .andExpect(jsonPath("$.commissionCaps[1].categories[0]").value("AUTO_DOMMAGES"))
                .andExpect(jsonPath("$.commissionCaps[1].maxPercent").value("20"));
        mvc.perform(get(GN).param("date", "2000-06-01"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.commissionCaps.length()").value(0));
    }

    @Test
    void la_date_choisit_le_pack() throws Exception {
        mvc.perform(get(GN).param("date", "2999-06-01"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.version").value("2999.1"))
                .andExpect(jsonPath("$.taxes[0].rate").value("0.2"))
                .andExpect(jsonPath("$._links.self.href").value(GN + "?date=2999-06-01"));
    }

    @Test
    void sans_pack_en_vigueur_la_reponse_est_404() throws Exception {
        mvc.perform(get(GN).param("date", "1999-12-31"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("RESOURCE_NOT_FOUND"))
                .andExpect(jsonPath("$.detail").value("Aucun pack juridictionnel GN en vigueur au 1999-12-31."));
        mvc.perform(get(GN).param("date", "1999-12-31").header("Accept-Language", "en"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.detail").value("No GN jurisdiction pack in force on 1999-12-31."));
        mvc.perform(get("/api/v1/jurisdiction-packs/SN")).andExpect(status().isNotFound());
    }

    @Test
    void une_date_mal_formee_est_refusee() throws Exception {
        mvc.perform(get(GN).param("date", "31/12/2026"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.errors[0].pointer").value("/date"));
    }
}
