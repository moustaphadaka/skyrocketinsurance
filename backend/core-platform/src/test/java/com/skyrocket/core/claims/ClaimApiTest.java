package com.skyrocket.core.claims;

import static com.skyrocket.core.billing.BillingFixtures.AGENT;
import static com.skyrocket.core.billing.BillingFixtures.ANY;
import static com.skyrocket.core.support.TestUsers.user;
import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsInAnyOrder;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.matchesPattern;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import com.skyrocket.core.billing.BillingFixtures;
import com.skyrocket.core.billing.CashDesk;
import com.skyrocket.core.billing.PaymentInput;
import com.skyrocket.core.billing.PaymentService;
import com.skyrocket.core.messaging.internal.MemoryMessageBox;
import com.skyrocket.core.policy.Policy;
import com.skyrocket.core.policy.PolicyService;
import com.skyrocket.core.quote.Quote;
import com.skyrocket.core.quote.QuoteFixtures;
import com.skyrocket.core.quote.QuoteService;
import com.skyrocket.core.support.IntegrationTest;
import com.skyrocket.core.support.OwnerDatabase;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.JwtRequestPostProcessor;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/** Sinistres par l'API (contrat {@code claims.yaml}, §6.1 à §6.3) : déclaration, lecture, décisions. */
class ClaimApiTest extends IntegrationTest {

    static final String CLAIMS = "/api/v1/claims";

    @Autowired
    MockMvc mvc;

    @Autowired
    QuoteService quotes;

    @Autowired
    PaymentService payments;

    @Autowired
    CashDesk desk;

    @Autowired
    PolicyService policies;

    @Autowired
    MemoryMessageBox box;

    BillingFixtures fixtures;
    Policy policy;

    JwtRequestPostProcessor agent() {
        return user("agent", fixtures.tenant, "UNDERWRITER");
    }

    JwtRequestPostProcessor handler() {
        return user("sinistres", fixtures.tenant, "CLAIMS_HANDLER");
    }

    JwtRequestPostProcessor broker() {
        return user("courtier", fixtures.tenant, "BROKER");
    }

    /** Contrat RC (formule TIERS) émis aujourd'hui et payé en espèces. */
    void issued() {
        fixtures = BillingFixtures.withBank(quotes, box);
        Quote ready = fixtures.ready(LocalDate.now(ZoneOffset.UTC));
        fixtures.as(() -> desk.current(AGENT).orElseGet(() -> desk.open(AGENT, BigDecimal.ZERO)));
        fixtures.as(() -> payments.request(AGENT, ready.id(),
                new PaymentInput("CASH", null, null, null, "Mamadou Diallo")));
        policy = fixtures.as(() -> policies.bind(AGENT, ready.id(), ANY));
    }

    static MockHttpServletRequestBuilder json(String href, String etag, String key, String body) {
        MockHttpServletRequestBuilder request = post(href).contentType(MediaType.APPLICATION_JSON)
                .header("Idempotency-Key", key)
                .content(body);
        return etag == null ? request : request.header("If-Match", etag);
    }

    static MockHttpServletRequestBuilder json(String href, String etag, String body) {
        return json(href, etag, UUID.randomUUID().toString(), body);
    }

    String theft() {
        return """
                {"policyId": "%s", "occurredAt": "%s", "place": "Marché Madina, Conakry",
                 "latitude": 9.5370, "longitude": -13.6770, "nature": "THEFT",
                 "circumstances": "Vol du véhicule stationné devant le marché.", "policeReport": "PV-2027-0099",
                 "amicableReport": false, "driverName": "Mamadou Diallo",
                 "thirdParties": [], "victims": [], "witnesses": [{"name": "Aïssatou Bah", "phone": "+224620000001"}]}
                """.formatted(policy.id(), Instant.now());
    }

    @Test
    void la_declaration_rend_201_et_le_gestionnaire_ouvre_le_dossier() throws Exception {
        issued();

        var declared = mvc.perform(json(CLAIMS, null, theft()).with(agent()))
                .andExpect(status().isCreated())
                .andExpect(header().string("ETag", "\"0\""))
                .andExpect(header().string("Location", matchesPattern("^/api/v1/claims/[0-9a-f-]{36}$")))
                .andExpect(jsonPath("$.number").value(matchesPattern("^SIN-\\d{4}-000001$")))
                .andExpect(jsonPath("$.status").value("COVERAGE_REVIEW"))
                .andExpect(jsonPath("$.policy.id").value(policy.id().toString()))
                .andExpect(jsonPath("$.policy.number").value(policy.number()))
                .andExpect(jsonPath("$.party.name").value(policy.partyName()))
                .andExpect(jsonPath("$.nature").value("THEFT"))
                .andExpect(jsonPath("$.declaredBy").value("agent"))
                .andExpect(jsonPath("$.witnesses[0].name").value("Aïssatou Bah"))
                .andExpect(jsonPath("$.checks", hasSize(6)))
                .andExpect(jsonPath("$.checks[2].code").value("COVERAGE"))
                .andExpect(jsonPath("$.checks[2].outcome").value("FAILED"))
                .andExpect(jsonPath("$.checks[2].message").value(matchesPattern("^Aucune garantie souscrite.*Vol.*")))
                .andExpect(jsonPath("$.decision").doesNotExist())
                .andExpect(jsonPath("$.history", hasSize(2)))
                .andExpect(jsonPath("$._links.self.href").value(matchesPattern("^/api/v1/claims/[0-9a-f-]{36}$")))
                .andExpect(jsonPath("$._links.policy.href").value("/api/v1/policies/" + policy.id()))
                .andExpect(jsonPath("$._links.open").doesNotExist())
                .andExpect(jsonPath("$._links.reject").doesNotExist())
                .andReturn().getResponse();
        String location = declared.getHeader("Location");

        mvc.perform(get(location).with(handler()).header("Accept-Language", "en"))
                .andExpect(status().isOk())
                .andExpect(header().string("ETag", "\"0\""))
                .andExpect(jsonPath("$.checks[2].message").value(matchesPattern("^No subscribed coverage.*Theft.*")))
                .andExpect(jsonPath("$._links.open.href").value(location + "/opening"))
                .andExpect(jsonPath("$._links.reject.href").value(location + "/rejection"));
        mvc.perform(json(location + "/opening", null, "{}").with(handler()))
                .andExpect(status().isPreconditionRequired());
        mvc.perform(json(location + "/opening", "\"0\"", "{}").with(agent()))
                .andExpect(status().isForbidden());
        mvc.perform(json(location + "/opening", "\"0\"", "{}").with(handler()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors[0].pointer").value("/reason"));

        mvc.perform(json(location + "/opening", "\"0\"", "{\"reason\": \"Vol avec violence : geste commercial.\"}")
                        .with(handler()))
                .andExpect(status().isOk())
                .andExpect(header().string("ETag", "\"1\""))
                .andExpect(jsonPath("$.status").value("OPEN"))
                .andExpect(jsonPath("$.decision.motive").value("Vol avec violence : geste commercial."))
                .andExpect(jsonPath("$.decision.decidedBy").value("sinistres"))
                .andExpect(jsonPath("$.decision.reason").doesNotExist())
                .andExpect(jsonPath("$.history[2].from").value("COVERAGE_REVIEW"))
                .andExpect(jsonPath("$.history[2].to").value("OPEN"))
                .andExpect(jsonPath("$.history[2].by").value("sinistres"))
                .andExpect(jsonPath("$._links.open").doesNotExist());

        mvc.perform(json(location + "/rejection", "\"0\"", "{\"reason\": \"NOT_COVERED\", \"motive\": \"Non\"}")
                        .with(handler()))
                .andExpect(status().isPreconditionFailed());
        mvc.perform(json(location + "/rejection", "\"1\"", "{\"reason\": \"NOT_COVERED\", \"motive\": \"Non\"}")
                        .with(handler()))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("INVALID_STATE_TRANSITION"));
    }

    @Test
    void le_refus_est_motive_et_code() throws Exception {
        issued();
        String location = mvc.perform(json(CLAIMS, null, theft()).with(agent()))
                .andExpect(status().isCreated()).andReturn().getResponse().getHeader("Location");

        mvc.perform(json(location + "/rejection", "\"0\"", "{\"reason\": \"FLOOD\", \"motive\": \" \"}")
                        .with(handler()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors[*].pointer", containsInAnyOrder("/reason")));
        mvc.perform(json(location + "/rejection", "\"0\"", "{\"reason\": \"NOT_COVERED\", \"motive\": \" \"}")
                        .with(handler()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors[*].pointer", containsInAnyOrder("/motive")));
        mvc.perform(json(location + "/rejection", "\"0\"",
                        "{\"reason\": \"NOT_COVERED\", \"motive\": \"Le vol n'est pas souscrit.\"}").with(handler()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("REJECTED"))
                .andExpect(jsonPath("$.decision.reason").value("NOT_COVERED"))
                .andExpect(jsonPath("$.decision.motive").value("Le vol n'est pas souscrit."))
                .andExpect(jsonPath("$._links.reject").doesNotExist());
    }

    @Test
    void une_declaration_fausse_rend_400_avec_ses_pointeurs() throws Exception {
        issued();

        mvc.perform(json(CLAIMS, null, "{\"amicableReport\": false}").with(agent()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.errors[*].pointer", containsInAnyOrder("/policyId", "/occurredAt", "/place",
                        "/nature", "/circumstances")));
        mvc.perform(json(CLAIMS, null, """
                        {"policyId": "pas-un-uuid", "occurredAt": "hier", "place": "Kaloum", "nature": "FLOOD",
                         "circumstances": "Inondation.", "amicableReport": "oui", "victims": [{"injured": true}]}
                        """).with(agent()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors[*].pointer", containsInAnyOrder("/policyId", "/occurredAt", "/nature",
                        "/amicableReport")));
        mvc.perform(json(CLAIMS, null, theft().replace(policy.id().toString(), UUID.randomUUID().toString()))
                        .with(agent()))
                .andExpect(status().isNotFound());
    }

    @Test
    void le_courtier_ne_voit_que_ses_sinistres() throws Exception {
        issued();
        String mine = JsonPath.read(mvc.perform(json(CLAIMS, null, theft()).with(broker()))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString(), "$.id");
        String theirs = mvc.perform(json(CLAIMS, null, theft()).with(agent()))
                .andExpect(status().isCreated()).andReturn().getResponse().getHeader("Location");

        mvc.perform(get(theirs).with(broker())).andExpect(status().isNotFound());
        mvc.perform(get(CLAIMS).with(broker()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items", hasSize(1)))
                .andExpect(jsonPath("$.items[0].id").value(mine));
        mvc.perform(get(CLAIMS).param("status", "COVERAGE_REVIEW").param("limit", "1").with(handler()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items", hasSize(1)))
                .andExpect(jsonPath("$.nextCursor").isNotEmpty())
                .andExpect(jsonPath("$._links.next.href").exists());
        mvc.perform(get(CLAIMS).param("policyId", policy.id().toString()).with(handler()))
                .andExpect(jsonPath("$.items", hasSize(2)));
        mvc.perform(get(CLAIMS).param("status", "CLOSED").with(handler()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors[0].pointer").value("/status"));
    }

    @Test
    void la_meme_cle_d_idempotence_ne_declare_qu_un_sinistre_et_une_tache() throws Exception {
        issued();
        String key = UUID.randomUUID().toString();
        String body = theft();

        String first = mvc.perform(json(CLAIMS, null, key, body).with(agent()))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        String second = mvc.perform(json(CLAIMS, null, key, body).with(agent()))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();

        assertThat((String) JsonPath.read(second, "$.id")).isEqualTo(JsonPath.read(first, "$.id"));
        assertThat(OwnerDatabase.queryForInt("select count(*) from claims.claim where tenant_id = '"
                + fixtures.tenant + "'")).isEqualTo(1);
        assertThat(QuoteFixtures.tasks(fixtures.tenant)).filteredOn(task -> task.startsWith("CLAIM")).hasSize(1);
    }
}
