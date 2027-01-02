package com.skyrocket.core.org;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.contains;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import com.skyrocket.core.common.tenancy.TenantContext;
import com.skyrocket.core.support.IntegrationTest;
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

/** Délégations datées à double validation (§3.5) et convention de délégation (§3.3). */
class DelegationApiTest extends IntegrationTest {

    static final String POWERS = """
            {"products": ["AUTO-PART-GN", "MRH-GN"], "maxSumInsured": "400000000", "maxDiscountPercent": "20",
             "referralLevel": 1, "canIssue": true, "canCancel": false, "maxClaimPayment": "0"}""";

    @Autowired
    MockMvc mvc;

    @Autowired
    OrgRepository org;

    @Autowired
    DelegationRepository delegations;

    UUID tenant;
    String today = LocalDate.now(ZoneOffset.UTC).toString();

    @BeforeEach
    void tenant() {
        tenant = OrgFixtures.tenant();
        OrgFixtures.agreement(tenant, "CONV-1");
        TenantContext.callAs(tenant, () -> {
            org.insert(new Organization(null, "SIEGE", "Siège", OrganizationKind.HEAD_OFFICE, "DIST", null,
                    OrganizationStatus.ACTIVE, 0));
            org.insert(new Organization(null, "AG-1", "Agence 1", OrganizationKind.AGENCY, "DIST", "SIEGE",
                    OrganizationStatus.ACTIVE, 0));
            org.attach("agent.un", "AG-1");
            return null;
        });
    }

    JwtRequestPostProcessor as(String username, String... roles) {
        return jwt().jwt(token -> token.subject("sub-" + username)
                .claim("preferred_username", username)
                .claim("tenant_id", tenant.toString())
                .claim("realm_access", Map.of("roles", List.of(roles))));
    }

    JwtRequestPostProcessor admin(String username) {
        return as(username, "TENANT_ADMIN");
    }

    ResultActions submit(String holderType, String holder, String validFrom, String powers) throws Exception {
        return mvc.perform(post("/api/v1/delegations")
                .with(admin("adm"))
                .header("Idempotency-Key", UUID.randomUUID().toString())
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                        {"holderType": "%s", "holder": "%s", "validFrom": "%s", "powers": %s}"""
                        .formatted(holderType, holder, validFrom, powers)));
    }

    String submitted(String holderType, String holder, String validFrom) throws Exception {
        String body = submit(holderType, holder, validFrom, POWERS)
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        return JsonPath.read(body, "$.id");
    }

    ResultActions decide(String id, String action, String by, String body) throws Exception {
        return mvc.perform(post("/api/v1/delegations/" + id + "/" + action)
                .with(admin(by))
                .header("Idempotency-Key", UUID.randomUUID().toString())
                .contentType(MediaType.APPLICATION_JSON)
                .content(body));
    }

    @Test
    void proposer_puis_approuver_par_un_autre_administrateur_rend_la_delegation_en_vigueur() throws Exception {
        String id = submitted("USER", "agent.un", today);

        decide(id, "approve", "adm2", "{}")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("APPROVED"))
                .andExpect(jsonPath("$.proposedBy").value("adm"))
                .andExpect(jsonPath("$.decidedBy").value("adm2"))
                .andExpect(jsonPath("$.powers.maxSumInsured").value("400000000"))
                .andExpect(jsonPath("$.powers.products").value(contains("AUTO-PART-GN", "MRH-GN")));

        Delegation effective = TenantContext.callAs(tenant, () -> delegations
                .effective(HolderType.USER, "agent.un", LocalDate.now(ZoneOffset.UTC))
                .orElseThrow());
        assertThat(effective.id()).hasToString(id);
        assertThat(effective.powers().maxDiscountPercent()).isEqualByComparingTo("20");
    }

    @Test
    void la_regle_d_acquisition_fait_l_aller_retour() throws Exception {
        String body = mvc.perform(post("/api/v1/delegations")
                        .with(admin("adm"))
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"holderType": "ORGANIZATION", "holder": "AG-1", "validFrom": "%s", "powers": %s,
                                 "commission": {"acquisition": "ISSUANCE"}}""".formatted(today, POWERS)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.commission.acquisition").value("ISSUANCE"))
                .andReturn().getResponse().getContentAsString();
        String id = JsonPath.read(body, "$.id");

        decide(id, "approve", "adm2", "{}")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.commission.acquisition").value("ISSUANCE"));
        mvc.perform(get("/api/v1/delegations/" + id).with(admin("adm")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.commission.acquisition").value("ISSUANCE"));
        mvc.perform(get("/api/v1/delegations/" + submitted("USER", "agent.un", today)).with(admin("adm")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.commission").doesNotExist());
    }

    @Test
    void celui_qui_propose_ne_peut_pas_approuver() throws Exception {
        String id = submitted("ORGANIZATION", "AG-1", today);

        decide(id, "approve", "adm", "{}")
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("SEPARATION_OF_DUTIES"));
        decide(id, "reject", "adm", "{\"reason\": \"Je me ravise\"}")
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("SEPARATION_OF_DUTIES"));
    }

    @Test
    void une_proposition_en_attente_ne_compte_pas() throws Exception {
        submitted("ORGANIZATION", "AG-1", today);

        assertThat(TenantContext.callAs(tenant, () -> delegations
                        .effective(HolderType.ORGANIZATION, "AG-1", LocalDate.now(ZoneOffset.UTC))))
                .isEmpty();
    }

    @Test
    void une_delegation_future_ne_s_applique_qu_a_sa_date() throws Exception {
        LocalDate now = LocalDate.now(ZoneOffset.UTC);
        String current = submitted("ORGANIZATION", "AG-1", now.toString());
        decide(current, "approve", "adm2", "{}").andExpect(status().isOk());
        String future = submitted("ORGANIZATION", "AG-1", now.plusDays(10).toString());
        decide(future, "approve", "adm2", "{}").andExpect(status().isOk());

        assertThat(TenantContext.callAs(tenant, () -> delegations.effective(HolderType.ORGANIZATION, "AG-1", now)))
                .map(delegation -> delegation.id().toString()).contains(current);
        assertThat(TenantContext.callAs(tenant, () -> delegations.effective(HolderType.ORGANIZATION, "AG-1",
                        now.plusDays(10))))
                .map(delegation -> delegation.id().toString()).contains(future);
        mvc.perform(get("/api/v1/delegations").param("holderType", "ORGANIZATION").param("holder", "AG-1")
                        .with(admin("adm")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[*].id").value(contains(future, current)));
    }

    @Test
    void decider_deux_fois_est_refuse() throws Exception {
        String id = submitted("ORGANIZATION", "AG-1", today);
        decide(id, "reject", "adm2", "{\"reason\": \"Plafond trop élevé\"}")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("REJECTED"))
                .andExpect(jsonPath("$.reason").value("Plafond trop élevé"));

        decide(id, "approve", "adm3", "{}")
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("INVALID_STATE_TRANSITION"));
    }

    @Test
    void un_titulaire_inconnu_est_refuse() throws Exception {
        submit("USER", "fantome", today, POWERS)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors[0].pointer").value("/holder"));
        submit("AGREEMENT", "CONV-NULLE", today, POWERS)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors[0].pointer").value("/holder"));
    }

    @Test
    void une_remise_maximale_hors_bornes_est_refusee() throws Exception {
        submit("ORGANIZATION", "AG-1", LocalDate.now(ZoneOffset.UTC).minusDays(1).toString(), """
                        {"products": ["auto"], "maxDiscountPercent": "120", "referralLevel": 4, "canIssue": true,
                         "canCancel": false, "maxSumInsured": "-1"}""")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors[*].pointer").value(contains(
                        "/validFrom", "/powers/products/0", "/powers/maxSumInsured", "/powers/maxDiscountPercent",
                        "/powers/referralLevel")));
    }

    @Test
    void la_convention_montre_ses_plafonds_en_vigueur_et_ses_propositions() throws Exception {
        String approved = submitted("AGREEMENT", "CONV-1", today);
        decide(approved, "approve", "adm2", "{}").andExpect(status().isOk());
        String pending = submitted("AGREEMENT", "CONV-1", LocalDate.now(ZoneOffset.UTC).plusDays(30).toString());

        mvc.perform(get("/api/v1/delegation-agreements").with(admin("adm")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[*].code").value(contains("CONV-1")))
                .andExpect(jsonPath("$.items[0].carrier").value("CARR"))
                .andExpect(jsonPath("$.items[0].distributor").value("DIST"));
        mvc.perform(get("/api/v1/delegation-agreements/CONV-1").with(admin("adm")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.commissionPercent").value("15.00"))
                .andExpect(jsonPath("$.remittanceDays").value(30))
                .andExpect(jsonPath("$.bordereauFrequency").value("MONTHLY"))
                .andExpect(jsonPath("$.effective.id").value(approved))
                .andExpect(jsonPath("$.effective.powers.maxDiscountPercent").value("20"))
                .andExpect(jsonPath("$.pending[*].id").value(contains(pending)));
        mvc.perform(get("/api/v1/delegation-agreements/CONV-NULLE").with(admin("adm")))
                .andExpect(status().isNotFound());
    }

    @Test
    void un_autre_locataire_ne_voit_pas_les_delegations() throws Exception {
        String id = submitted("ORGANIZATION", "AG-1", today);
        UUID other = OrgFixtures.tenant();
        JwtRequestPostProcessor stranger = jwt().jwt(token -> token.subject("sub-x")
                .claim("preferred_username", "adm-autre")
                .claim("tenant_id", other.toString())
                .claim("realm_access", Map.of("roles", List.of("TENANT_ADMIN"))));

        mvc.perform(get("/api/v1/delegations").with(stranger))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items").isEmpty());
        mvc.perform(post("/api/v1/delegations/" + id + "/approve")
                        .with(stranger)
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isNotFound());
    }

    @Test
    void seul_tenant_admin_gere_les_delegations() throws Exception {
        mvc.perform(get("/api/v1/delegations").with(as("agent.un", "UNDERWRITER"))).andExpect(status().isForbidden());
        mvc.perform(get("/api/v1/delegation-agreements").with(as("agent.un", "UNDERWRITER")))
                .andExpect(status().isForbidden());
    }

    @Test
    void chaque_decision_est_au_journal() throws Exception {
        String approved = submitted("ORGANIZATION", "AG-1", today);
        decide(approved, "approve", "adm2", "{}").andExpect(status().isOk());
        String rejected = submitted("USER", "agent.un", today);
        decide(rejected, "reject", "adm2", "{\"reason\": \"Non\"}").andExpect(status().isOk());

        assertThat(OrgFixtures.auditActions(tenant)).containsSubsequence(
                "delegation.proposed:ORGANIZATION AG-1",
                "delegation.approved:ORGANIZATION AG-1",
                "delegation.proposed:USER agent.un",
                "delegation.rejected:USER agent.un");
    }
}
