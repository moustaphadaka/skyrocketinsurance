package com.skyrocket.core.org;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import com.skyrocket.core.common.tenancy.TenantContext;
import com.skyrocket.core.support.IntegrationTest;
import com.skyrocket.core.support.OwnerDatabase;
import java.sql.Connection;
import java.sql.ResultSet;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.JwtRequestPostProcessor;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

/** Règle d'acquisition des commissions portée par la délégation d'une organisation intermédiaire (§3.3, §5.8). */
class DelegationCommissionTest extends IntegrationTest {

    @Autowired
    MockMvc mvc;

    @Autowired
    OrgRepository org;

    @Autowired
    Intermediaries intermediaries;

    UUID tenant;
    LocalDate today = LocalDate.now(ZoneOffset.UTC);

    @BeforeEach
    void tenant() {
        tenant = OrgFixtures.tenant();
        TenantContext.callAs(tenant, () -> {
            org.insert(new Organization(null, "SIEGE", "Siège", OrganizationKind.HEAD_OFFICE, "DIST", null,
                    OrganizationStatus.ACTIVE, 0));
            org.insert(new Organization(null, "DIR-1", "Direction commerciale", OrganizationKind.DIRECTION, "DIST",
                    "SIEGE", OrganizationStatus.ACTIVE, 0));
            org.insert(new Organization(null, "AG-1", "Agent général Kaloum", OrganizationKind.GENERAL_AGENT, "DIST",
                    "DIR-1", OrganizationStatus.ACTIVE, 0));
            org.attach("awa", "AG-1");
            return null;
        });
    }

    JwtRequestPostProcessor admin(String username) {
        return jwt().jwt(token -> token.subject("sub-" + username)
                .claim("preferred_username", username)
                .claim("tenant_id", tenant.toString())
                .claim("realm_access", Map.of("roles", List.of("TENANT_ADMIN"))));
    }

    ResultActions submit(String holderType, String holder, LocalDate validFrom, String commission) throws Exception {
        return mvc.perform(post("/api/v1/delegations")
                .with(admin("adm"))
                .header("Idempotency-Key", UUID.randomUUID().toString())
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                        {"holderType": "%s", "holder": "%s", "validFrom": "%s", "powers": %s%s}"""
                        .formatted(holderType, holder, validFrom, DelegationApiTest.POWERS,
                                commission == null ? "" : ", \"commission\": " + commission)));
    }

    String submitted(String holder, LocalDate validFrom, String commission) throws Exception {
        String body = submit("ORGANIZATION", holder, validFrom, commission)
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        return JsonPath.read(body, "$.id");
    }

    void approve(String id) throws Exception {
        mvc.perform(post("/api/v1/delegations/" + id + "/approve")
                        .with(admin("adm2"))
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isOk());
    }

    CommissionAcquisition acquisition(String organization, LocalDate on) {
        return TenantContext.callAs(tenant, () -> intermediaries.acquisition(organization, on));
    }

    @Test
    void une_organisation_intermediaire_porte_sa_regle_d_acquisition() throws Exception {
        String body = submit("ORGANIZATION", "AG-1", today, "{\"acquisition\": \"ISSUANCE\"}")
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("PENDING"))
                .andExpect(jsonPath("$.commission.acquisition").value("ISSUANCE"))
                .andReturn().getResponse().getContentAsString();
        String id = JsonPath.read(body, "$.id");
        try (Connection owner = OwnerDatabase.connect();
                ResultSet rs = owner.createStatement().executeQuery(
                        "select details->'commission'->>'acquisition' from audit.entry where tenant_id = '" + tenant
                                + "' and action = 'delegation.proposed'")) {
            assertThat(rs.next()).isTrue();
            assertThat(rs.getString(1)).isEqualTo("ISSUANCE");
        }

        approve(id);

        assertThat(acquisition("AG-1", today)).isEqualTo(CommissionAcquisition.ISSUANCE);
    }

    @Test
    void sans_regle_l_acquisition_est_a_l_encaissement() throws Exception {
        approve(submitted("AG-1", today, null));

        assertThat(acquisition("AG-1", today)).isEqualTo(CommissionAcquisition.COLLECTION);
        assertThat(acquisition("AG-INCONNU", today)).isEqualTo(CommissionAcquisition.COLLECTION);
    }

    @Test
    void une_regle_en_attente_ne_s_applique_pas() throws Exception {
        submitted("AG-1", today, "{\"acquisition\": \"ISSUANCE\"}");

        assertThat(acquisition("AG-1", today)).isEqualTo(CommissionAcquisition.COLLECTION);
    }

    @Test
    void une_regle_pour_un_utilisateur_est_refusee() throws Exception {
        submit("USER", "awa", today, "{\"acquisition\": \"ISSUANCE\"}")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors[0].pointer").value("/commission"));
    }

    @Test
    void une_regle_pour_une_direction_est_refusee() throws Exception {
        submit("ORGANIZATION", "DIR-1", today, "{\"acquisition\": \"ISSUANCE\"}")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors[0].pointer").value("/commission"));
        submit("ORGANIZATION", "AG-1", today, "{\"acquisition\": \"A_LA_SIGNATURE\"}")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors[0].pointer").value("/commission/acquisition"));
    }

    @Test
    void la_regle_suit_la_delegation_en_vigueur() throws Exception {
        approve(submitted("AG-1", today, "{\"acquisition\": \"COLLECTION\"}"));
        approve(submitted("AG-1", today.plusDays(10), "{\"acquisition\": \"ISSUANCE\"}"));

        assertThat(acquisition("AG-1", today)).isEqualTo(CommissionAcquisition.COLLECTION);
        assertThat(acquisition("AG-1", today.plusDays(9))).isEqualTo(CommissionAcquisition.COLLECTION);
        assertThat(acquisition("AG-1", today.plusDays(10))).isEqualTo(CommissionAcquisition.ISSUANCE);
    }
}
