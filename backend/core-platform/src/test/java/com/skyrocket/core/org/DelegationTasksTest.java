package com.skyrocket.core.org;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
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
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.JwtRequestPostProcessor;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

/** Une proposition de délégation ouvre sa tâche d'approbation pour les autres administrateurs (§3.6 n°4). */
class DelegationTasksTest extends IntegrationTest {

    @Autowired
    MockMvc mvc;

    @Autowired
    OrgRepository org;

    UUID tenant;

    @BeforeEach
    void tenant() {
        tenant = OrgFixtures.tenant();
        TenantContext.callAs(tenant, () -> {
            org.insert(new Organization(null, "SIEGE", "Siège", OrganizationKind.HEAD_OFFICE, "DIST", null,
                    OrganizationStatus.ACTIVE, 0));
            org.attach("agent.un", "SIEGE");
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

    /** « type statut issue file exclus objet titre lien », par création. */
    List<String> tasks() throws SQLException {
        List<String> tasks = new ArrayList<>();
        try (Connection owner = OwnerDatabase.connect();
                ResultSet rs = owner.createStatement().executeQuery(
                        "select kind, status, coalesce(outcome, '-'), queue, array_to_string(excluded_usernames, ','),"
                                + " subject_type || ':' || subject_id, title_fr, link from task.task"
                                + " where tenant_id = '" + tenant + "' order by created_at, id")) {
            while (rs.next()) {
                tasks.add(String.join(" ", rs.getString(1), rs.getString(2), rs.getString(3), rs.getString(4),
                        "[" + rs.getString(5) + "]", rs.getString(6), rs.getString(7), rs.getString(8)));
            }
        }
        return tasks;
    }

    @Test
    void proposer_une_delegation_ouvre_son_approbation_pour_les_autres_administrateurs() throws Exception {
        String id = propose();

        assertThat(tasks()).containsExactly("DELEGATION_APPROVAL OPEN - TENANT_ADMIN [adm] DELEGATION:" + id
                + " Approuver la délégation de agent.un /administration/delegations?type=USER&holder=agent.un");
    }

    @Test
    void decider_ferme_l_approbation() throws Exception {
        String approved = propose();
        String rejected = propose();

        decide(approved, "approve", "adm2", "{}").andExpect(status().isOk());
        decide(rejected, "reject", "adm2", "{\"reason\": \"Trop large.\"}").andExpect(status().isOk());

        assertThat(tasks()).extracting(task -> task.substring(0, task.indexOf(" [")))
                .containsExactly(
                        "DELEGATION_APPROVAL COMPLETED APPROVED TENANT_ADMIN",
                        "DELEGATION_APPROVAL COMPLETED REJECTED TENANT_ADMIN");
    }

    @Test
    void une_decision_refusee_laisse_l_approbation_ouverte() throws Exception {
        String id = propose();

        decide(id, "approve", "adm", "{}").andExpect(status().isForbidden());

        assertThat(tasks()).singleElement().asString().startsWith("DELEGATION_APPROVAL OPEN");
    }
}
