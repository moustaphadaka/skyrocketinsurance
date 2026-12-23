package com.skyrocket.core.task;

import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.hasSize;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import com.skyrocket.core.common.security.Actor;
import com.skyrocket.core.common.tenancy.TenantContext;
import com.skyrocket.core.support.IntegrationTest;
import com.skyrocket.core.support.OwnerDatabase;
import com.skyrocket.kernel.error.LocalizedMessage;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Locale;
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

/** API de la corbeille (§9.11) : lecture par portée, prise, remise, fin et tâche libre. */
class TaskApiTest extends IntegrationTest {

    static final String TASKS = "/api/v1/tasks";

    @Autowired
    MockMvc mvc;

    @Autowired
    Tasks tasks;

    UUID tenant;

    @BeforeEach
    void tenant() {
        tenant = UUID.randomUUID();
        String code = "TSK-" + tenant.toString().substring(0, 8).toUpperCase(Locale.ROOT);
        OwnerDatabase.execute(
                "insert into org.tenant (id, code, name) values ('%s', '%s', 'Assureur %s')".formatted(tenant, code, code));
    }

    JwtRequestPostProcessor as(String username, String... roles) {
        return jwt().jwt(token -> token.subject("sub-" + username)
                .claim("preferred_username", username)
                .claim("tenant_id", tenant.toString())
                .claim("realm_access", Map.of("roles", List.of(roles))));
    }

    JwtRequestPostProcessor dj() {
        return as("dj", "LEGAL_REVIEWER");
    }

    UUID legalReview() {
        return TenantContext.callAs(tenant, () -> tasks.open(new OpenTask(
                TaskKind.PRODUCT_LEGAL_REVIEW,
                LocalizedMessage.of("Revue juridique de AUTO 1.0", "Legal review of AUTO 1.0"),
                "PRODUCT_VERSION", UUID.randomUUID(), "AUTO 1.0", "/produits/atelier/AUTO/1.0",
                "LEGAL_REVIEWER", Set.of("sub-dt"), Set.of()), new Actor("sub-dt", "dt", Set.of("PRODUCT_DESIGNER"))));
    }

    ResultActions postTo(String path, String body, JwtRequestPostProcessor who) throws Exception {
        return mvc.perform(post(path)
                .with(who)
                .header("Idempotency-Key", UUID.randomUUID().toString())
                .contentType(MediaType.APPLICATION_JSON)
                .content(body));
    }

    String createManual(String body) throws Exception {
        String response = postTo(TASKS, body, as("adm", "TENANT_ADMIN"))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        return JsonPath.read(response, "$.id");
    }

    @Test
    void ma_corbeille_par_defaut_reunit_mes_taches_et_celles_a_prendre() throws Exception {
        UUID review = legalReview();
        String mine = createManual("{\"title\": \"Relire la notice\", \"assignee\": \"dj\"}");
        createManual("{\"title\": \"Pour un autre\", \"assignee\": \"dj2\"}");

        mvc.perform(get(TASKS).with(dj()))
                .andExpect(status().isOk())
                .andExpect(header().string("Content-Language", "fr"))
                // Par échéance : la tâche libre (72 h) avant la revue juridique (120 h).
                .andExpect(jsonPath("$.items[*].id").value(contains(mine, review.toString())))
                .andExpect(jsonPath("$.items[1].kind").value("PRODUCT_LEGAL_REVIEW"))
                .andExpect(jsonPath("$.items[1].title").value("Revue juridique de AUTO 1.0"))
                .andExpect(jsonPath("$.items[1].subject.type").value("PRODUCT_VERSION"))
                .andExpect(jsonPath("$.items[1].subject.label").value("AUTO 1.0"))
                .andExpect(jsonPath("$.items[1].link").value("/produits/atelier/AUTO/1.0"))
                .andExpect(jsonPath("$.items[1].queue").value("LEGAL_REVIEWER"))
                .andExpect(jsonPath("$.items[1].status").value("OPEN"))
                .andExpect(jsonPath("$.items[1].overdue").value(false))
                .andExpect(jsonPath("$.items[1].dueAt").isString())
                .andExpect(jsonPath("$.items[1].assignee").doesNotExist())
                .andExpect(jsonPath("$.items[0].subject").doesNotExist())
                .andExpect(jsonPath("$._links.self.href").value(TASKS));
        mvc.perform(get(TASKS).param("assignee", "me").with(dj()))
                .andExpect(jsonPath("$.items[*].id").value(contains(mine)));
        mvc.perform(get(TASKS).param("assignee", "claimable").with(dj()))
                .andExpect(jsonPath("$.items[*].id").value(contains(review.toString())));
        mvc.perform(get(TASKS).header("Accept-Language", "en").with(dj()))
                .andExpect(header().string("Content-Language", "en"))
                .andExpect(jsonPath("$.items[1].title").value("Legal review of AUTO 1.0"));
    }

    @Test
    void les_liens_annoncent_les_actions_possibles() throws Exception {
        UUID review = legalReview();
        String manual = createManual("{\"title\": \"Vérifier\", \"queue\": \"LEGAL_REVIEWER\"}");

        mvc.perform(get(TASKS + "/" + review).with(dj()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$._links.self.href").value(TASKS + "/" + review))
                .andExpect(jsonPath("$._links.claim.href").value(TASKS + "/" + review + "/claim"))
                .andExpect(jsonPath("$._links.release").doesNotExist())
                .andExpect(jsonPath("$._links.complete").doesNotExist());
        mvc.perform(get(TASKS + "/" + manual).with(dj()))
                .andExpect(jsonPath("$._links.claim").exists())
                .andExpect(jsonPath("$._links.complete.href").value(TASKS + "/" + manual + "/complete"));
        // L'auteur de la version voit la revue mais ne peut pas la prendre.
        mvc.perform(get(TASKS + "/" + review).with(as("dt", "PRODUCT_DESIGNER", "LEGAL_REVIEWER")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$._links.claim").doesNotExist());
        postTo(TASKS + "/" + review + "/claim", "", as("dt", "PRODUCT_DESIGNER", "LEGAL_REVIEWER"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("SEPARATION_OF_DUTIES"));
    }

    @Test
    void prendre_puis_rendre() throws Exception {
        UUID review = legalReview();

        postTo(TASKS + "/" + review + "/claim", "", dj())
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.assignee").value("dj"))
                .andExpect(jsonPath("$._links.release").exists())
                .andExpect(jsonPath("$._links.claim").doesNotExist());
        postTo(TASKS + "/" + review + "/claim", "", as("dj2", "LEGAL_REVIEWER"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("INVALID_STATE_TRANSITION"))
                .andExpect(jsonPath("$.detail").value(containsString("dj")));
        postTo(TASKS + "/" + review + "/complete", "{}", dj())
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.detail").value(containsString("atelier")));
        postTo(TASKS + "/" + review + "/release", "", dj())
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.assignee").doesNotExist());
    }

    @Test
    void creer_une_tache_libre_rend_201() throws Exception {
        String due = LocalDate.now(ZoneOffset.UTC).plusDays(3).toString();

        String body = postTo(TASKS, """
                        {"title": "Vérifier la notice", "description": "Comparer avec le pack.",
                         "queue": "LEGAL_REVIEWER", "dueDate": "%s"}""".formatted(due), as("adm", "TENANT_ADMIN"))
                .andExpect(status().isCreated())
                .andExpect(header().string("Location", containsString(TASKS + "/")))
                .andExpect(jsonPath("$.kind").value("MANUAL"))
                .andExpect(jsonPath("$.title").value("Vérifier la notice"))
                .andExpect(jsonPath("$.description").value("Comparer avec le pack."))
                .andExpect(jsonPath("$.createdBy").value("adm"))
                .andExpect(jsonPath("$.dueAt").value(LocalDate.parse(due).plusDays(1) + "T00:00:00Z"))
                .andReturn().getResponse().getContentAsString();
        String id = JsonPath.read(body, "$.id");

        postTo(TASKS + "/" + id + "/complete", "{\"comment\": \"Conforme.\"}", dj())
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("COMPLETED"))
                .andExpect(jsonPath("$.outcome").value("DONE"))
                .andExpect(jsonPath("$.comment").value("Conforme."))
                .andExpect(jsonPath("$.completedBy").value("dj"))
                .andExpect(jsonPath("$.completedAt").isString())
                .andExpect(jsonPath("$._links.complete").doesNotExist());
        mvc.perform(get(TASKS).param("status", "COMPLETED").with(dj()))
                .andExpect(jsonPath("$.items[*].id").value(contains(id)));
    }

    @Test
    void une_demande_mal_formee_signale_chaque_champ() throws Exception {
        postTo(TASKS, "{\"title\": \"\", \"queue\": \"INCONNU\", \"dueDate\": \"23/12/2026\"}", as("adm", "TENANT_ADMIN"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.errors[*].pointer").value(contains("/title", "/queue", "/dueDate")));
        mvc.perform(get(TASKS).param("assignee", "tous").param("status", "FINI").with(dj()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors[*].pointer").value(contains("/assignee", "/status")));
        postTo(TASKS, "{\"title\": \"Pas admin\", \"queue\": \"LEGAL_REVIEWER\"}", dj())
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("ACCESS_DENIED"));
        mvc.perform(get(TASKS + "/" + UUID.randomUUID()).with(dj()))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("RESOURCE_NOT_FOUND"));
    }

    @Test
    void seul_l_administrateur_voit_toutes_les_taches() throws Exception {
        legalReview();
        createManual("{\"title\": \"Pour dj2\", \"assignee\": \"dj2\"}");

        mvc.perform(get(TASKS).param("assignee", "all").with(as("adm", "TENANT_ADMIN")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items", hasSize(2)));
        mvc.perform(get(TASKS).param("assignee", "all").with(dj()))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("ACCESS_DENIED"));
    }

    @Test
    void le_resume_alimente_le_compteur() throws Exception {
        UUID review = legalReview();
        createManual("{\"title\": \"Relire\", \"assignee\": \"dj\"}");
        OwnerDatabase.execute("update task.task set due_at = now() - interval '1 hour' where id = '" + review + "'");

        mvc.perform(get(TASKS + "/summary").with(dj()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.open").value(2))
                .andExpect(jsonPath("$.overdue").value(1))
                .andExpect(jsonPath("$.assignedToMe").value(1))
                .andExpect(jsonPath("$._links.self.href").value(TASKS + "/summary"))
                .andExpect(jsonPath("$._links.inbox.href").value(TASKS));
        mvc.perform(get(TASKS + "/" + review).with(dj())).andExpect(jsonPath("$.overdue").value(true));
    }

    @Test
    void la_liste_se_pagine_par_curseur() throws Exception {
        legalReview();
        legalReview();
        legalReview();

        String first = mvc.perform(get(TASKS).param("limit", "2").with(dj()))
                .andExpect(jsonPath("$.items", hasSize(2)))
                .andExpect(jsonPath("$.nextCursor").isString())
                .andReturn().getResponse().getContentAsString();
        mvc.perform(get(TASKS).param("limit", "2").param("cursor", (String) JsonPath.read(first, "$.nextCursor")).with(dj()))
                .andExpect(jsonPath("$.items", hasSize(1)))
                .andExpect(jsonPath("$.nextCursor").doesNotExist());
    }
}
