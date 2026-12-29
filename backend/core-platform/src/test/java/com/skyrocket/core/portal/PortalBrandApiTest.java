package com.skyrocket.core.portal;

import static org.hamcrest.Matchers.containsString;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.skyrocket.core.support.IntegrationTest;
import com.skyrocket.core.support.OwnerDatabase;
import java.util.Locale;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.web.servlet.MockMvc;

/** Marque publique de l'espace client (§5.12, décision n°16) : lue sans jeton, par le code du locataire. */
class PortalBrandApiTest extends IntegrationTest {

    @Autowired
    MockMvc mvc;

    /** Nouveau locataire de code unique ; rend son code. */
    static String tenant(String name) {
        UUID id = UUID.randomUUID();
        String code = "PORTAL-" + id.toString().substring(0, 8).toUpperCase(Locale.ROOT);
        OwnerDatabase.execute("insert into org.tenant (id, code, name) values ('%s', '%s', '%s')"
                .formatted(id, code, name));
        return code;
    }

    @Test
    void la_marque_du_locataire_se_lit_sans_jeton() throws Exception {
        String code = tenant("Assureur Portail");
        OwnerDatabase.execute("""
                insert into org.brand (tenant_id, display_name, primary_color)
                select id, 'Assurances du Fleuve', '#1F6F4A' from org.tenant where code = '%s'
                """.formatted(code));

        mvc.perform(get("/api/v1/portal/{tenant}/brand", code))
                .andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", containsString("no-store")))
                .andExpect(jsonPath("$.code").value(code))
                .andExpect(jsonPath("$.name").value("Assurances du Fleuve"))
                .andExpect(jsonPath("$.primaryColor").value("#1F6F4A"))
                .andExpect(jsonPath("$.tenantId").doesNotExist());
    }

    @Test
    void sans_marque_enregistree_le_nom_du_locataire_et_la_couleur_par_defaut() throws Exception {
        String code = tenant("Assureur Sans Marque");

        mvc.perform(get("/api/v1/portal/{tenant}/brand", code))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.name").value("Assureur Sans Marque"))
                .andExpect(jsonPath("$.primaryColor").value("#0B3D91"));
    }

    @Test
    void un_locataire_inconnu_donne_404() throws Exception {
        mvc.perform(get("/api/v1/portal/{tenant}/brand", "INCONNU-0000"))
                .andExpect(status().isNotFound())
                .andExpect(header().string("Cache-Control", containsString("no-store")))
                .andExpect(jsonPath("$.code").value("RESOURCE_NOT_FOUND"));
        mvc.perform(get("/api/v1/portal/{tenant}/brand", "skyrocket"))
                .andExpect(status().isNotFound());
    }
}
