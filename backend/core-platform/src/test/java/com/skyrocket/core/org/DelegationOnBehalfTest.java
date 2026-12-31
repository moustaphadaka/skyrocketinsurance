package com.skyrocket.core.org;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import com.skyrocket.core.common.security.Actor;
import com.skyrocket.core.common.tenancy.TenantContext;
import com.skyrocket.core.support.IntegrationTest;
import com.skyrocket.core.support.OwnerDatabase;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.JwtRequestPostProcessor;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

/**
 * Double validation des délégations au nom d'un autre administrateur (ADR-0049) : le proposant seul en poste approuve
 * ou rejette avec son motif et son code ; les quatre yeux sont levés, tracés et la file des administrateurs prévenue.
 */
class DelegationOnBehalfTest extends IntegrationTest {

    static final String LINK = "/administration/delegations?type=USER&holder=agent.un";
    static final String ON_BEHALF = """
            "onBehalf": {"reason": "Seul administrateur en poste cette semaine", "code": "48213907"}""";

    @Autowired
    MockMvc mvc;

    @Autowired
    OrgRepository org;

    @Autowired
    AdminCodeService codes;

    UUID tenant;

    @BeforeEach
    void tenant() {
        tenant = OrgFixtures.tenant();
        TenantContext.callAs(tenant, () -> {
            org.insert(new Organization(null, "SIEGE", "Siège", OrganizationKind.HEAD_OFFICE, "DIST", null,
                    OrganizationStatus.ACTIVE, 0));
            org.attach("agent.un", "SIEGE");
            codes.define(new Actor("sub-adm", "adm", Set.of("TENANT_ADMIN")), "48213907", null);
            codes.define(new Actor("sub-adm2", "adm2", Set.of("TENANT_ADMIN")), "52719384", null);
            return null;
        });
    }

    JwtRequestPostProcessor admin(String username) {
        return jwt().jwt(token -> token.subject("sub-" + username)
                .claim("preferred_username", username)
                .claim("tenant_id", tenant.toString())
                .claim("realm_access", Map.of("roles", List.of("TENANT_ADMIN"))));
    }

    String propose() throws Exception {
        String body = mvc.perform(post("/api/v1/delegations")
                        .with(admin("adm"))
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"holderType": "USER", "holder": "agent.un", "validFrom": "%s",
                                 "powers": {"products": ["AUTO-PART-GN"], "referralLevel": 0, "canIssue": true,
                                            "canCancel": false}}""".formatted(LocalDate.now(ZoneOffset.UTC))))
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

    /** Tâches des délégations, « type statut issue file [exclus] » (sans l'avis de définition des codes). */
    List<String> tasks() throws SQLException {
        List<String> tasks = new ArrayList<>();
        try (Connection owner = OwnerDatabase.connect();
                ResultSet rs = owner.createStatement().executeQuery(
                        "select kind, status, coalesce(outcome, '-'), queue, array_to_string(excluded_usernames, ',')"
                                + " from task.task where tenant_id = '" + tenant + "' and link = '" + LINK + "'"
                                + " order by created_at, id")) {
            while (rs.next()) {
                tasks.add(String.join(" ", rs.getString(1), rs.getString(2), rs.getString(3), rs.getString(4),
                        "[" + rs.getString(5) + "]"));
            }
        }
        return tasks;
    }

    String audit(String action) {
        return OwnerDatabase.queryForString("select details::text from audit.entry where tenant_id = '" + tenant
                + "' and action = '" + action + "' order by sequence desc limit 1");
    }

    @Test
    void le_proposant_approuve_au_nom_d_un_autre_administrateur() throws Exception {
        String id = propose();

        mvc.perform(get("/api/v1/delegations/" + id).with(admin("adm")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$._links.approveOnBehalf.href").value("/api/v1/delegations/" + id + "/approve"))
                .andExpect(jsonPath("$._links.rejectOnBehalf.href").value("/api/v1/delegations/" + id + "/reject"))
                .andExpect(jsonPath("$._links.approve").doesNotExist());
        mvc.perform(get("/api/v1/delegations/" + id).with(admin("adm2")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$._links.approve.href").value("/api/v1/delegations/" + id + "/approve"))
                .andExpect(jsonPath("$._links.approveOnBehalf").doesNotExist());

        decide(id, "approve", "adm", "{" + ON_BEHALF + "}")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("APPROVED"))
                .andExpect(jsonPath("$.decidedBy").value("adm"))
                .andExpect(jsonPath("$.onBehalfReason").value("Seul administrateur en poste cette semaine"))
                .andExpect(jsonPath("$._links.approveOnBehalf").doesNotExist());

        String details = audit("delegation.approved");
        assertThat(details).contains("\"onBehalf\": true", "\"onBehalfOf\": \"TENANT_ADMIN\"",
                "\"fourEyesLifted\": true", "\"onBehalfReason\": \"Seul administrateur en poste cette semaine\"");
        assertThat(details).doesNotContain("48213907");
        assertThat(tasks()).containsExactly(
                "DELEGATION_APPROVAL COMPLETED APPROVED_ON_BEHALF TENANT_ADMIN [adm]",
                "INFORMATION_NOTICE OPEN - TENANT_ADMIN [adm]");
    }

    @Test
    void un_autre_administrateur_n_a_pas_de_recours() throws Exception {
        String id = propose();

        decide(id, "approve", "adm2", "{\"onBehalf\": {\"reason\": \"Par précaution, au nom de\", \"code\": \"52719384\"}}")
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("ON_BEHALF_NOT_NEEDED"));

        assertThat(tasks()).containsExactly("DELEGATION_APPROVAL OPEN - TENANT_ADMIN [adm]");
    }

    @Test
    void le_rejet_au_nom_de_garde_son_motif_de_rejet() throws Exception {
        String id = propose();

        decide(id, "reject", "adm", "{" + ON_BEHALF + "}")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors[0].pointer").value("/reason"));

        decide(id, "reject", "adm", "{\"reason\": \"Plafond de remise trop large.\", " + ON_BEHALF + "}")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("REJECTED"))
                .andExpect(jsonPath("$.reason").value("Plafond de remise trop large."))
                .andExpect(jsonPath("$.onBehalfReason").value("Seul administrateur en poste cette semaine"));

        assertThat(audit("delegation.rejected")).contains("\"reason\": \"Plafond de remise trop large.\"",
                "\"onBehalfReason\": \"Seul administrateur en poste cette semaine\"");
        assertThat(tasks()).containsExactly(
                "DELEGATION_APPROVAL COMPLETED REJECTED_ON_BEHALF TENANT_ADMIN [adm]",
                "INFORMATION_NOTICE OPEN - TENANT_ADMIN [adm]");
    }

    @Test
    void sans_recours_le_proposant_reste_refuse() throws Exception {
        String id = propose();

        decide(id, "approve", "adm", "{}")
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("SEPARATION_OF_DUTIES"));
        decide(id, "approve", "adm2", "{}")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.onBehalfReason").doesNotExist());
    }
}
