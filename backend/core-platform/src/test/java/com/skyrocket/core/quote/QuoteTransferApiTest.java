package com.skyrocket.core.quote;

import static com.skyrocket.core.support.TestUsers.user;
import static org.hamcrest.Matchers.endsWith;
import static org.hamcrest.Matchers.hasSize;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.skyrocket.core.common.security.Actor;
import com.skyrocket.core.common.tenancy.TenantContext;
import com.skyrocket.core.support.IntegrationTest;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.JwtRequestPostProcessor;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/** API de la transmission (contrat {@code quote.yaml}) : du courtier à l'agent, compléments, prise en charge, refus. */
class QuoteTransferApiTest extends IntegrationTest {

    static final String QUOTES = "/api/v1/quotes";
    static final Pattern CODE = Pattern.compile("\\b(\\d{6})\\b");

    @Autowired
    MockMvc mvc;

    @Autowired
    com.skyrocket.core.org.AdminCodeService adminCodes;

    UUID tenant;
    UUID diallo;
    String phone;

    @BeforeEach
    void tenantWithClient() {
        tenant = QuoteFixtures.tenant();
        diallo = QuoteFixtures.party(tenant, "Mamadou", "Diallo");
        phone = "+22462" + String.valueOf(System.nanoTime()).substring(4, 11);
        QuoteFixtures.phone(tenant, diallo, phone, true, false);
    }

    JwtRequestPostProcessor broker() {
        return user("courtier", tenant, "BROKER");
    }

    JwtRequestPostProcessor agent() {
        return user("agent", tenant, "UNDERWRITER");
    }

    JwtRequestPostProcessor admin() {
        return user("awa", tenant, "TENANT_ADMIN");
    }

    static MockHttpServletRequestBuilder action(String path, String etag, String body) {
        MockHttpServletRequestBuilder request = post(path)
                .header("Idempotency-Key", UUID.randomUUID().toString())
                .header("If-Match", etag);
        return body == null ? request : request.contentType(MediaType.APPLICATION_JSON).content(body);
    }

    /** Devis établi, émis et accepté par code par le courtier : adresse et ETag. */
    String[] accepted() throws Exception {
        String body = """
                {"partyId": "%s", "productCode": "AUTO-PART-GN", "versionNumber": "0.1", "plan": "TIERS", "options": [],
                 "inputs": {"puissanceFiscale": 7, "energie": "ESSENCE", "zone": "CONAKRY", "valeurVenale": 5000000,
                            "antivol": false},
                 "effectiveDate": "%s"}
                """.formatted(diallo, LocalDate.now(ZoneOffset.UTC).plusDays(10));
        String location = mvc.perform(post(QUOTES).contentType(MediaType.APPLICATION_JSON)
                        .header("Idempotency-Key", UUID.randomUUID().toString()).content(body).with(broker()))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getHeader("Location");
        mvc.perform(action(location + "/pricing", "\"0\"", null).with(broker())).andExpect(status().isOk());
        mvc.perform(action(location + "/issue", "\"1\"", null).with(broker())).andExpect(status().isOk());
        String etag = mvc.perform(action(location + "/acceptance-request", "\"2\"", "{\"channel\": \"SMS\"}")
                        .with(broker()))
                .andExpect(status().isOk())
                .andReturn().getResponse().getHeader("ETag");
        String messages = mvc.perform(get("/dev/messages").param("recipient", phone))
                .andReturn().getResponse().getContentAsString();
        Matcher code = CODE.matcher(messages);
        if (!code.find()) {
            throw new AssertionError("aucun code dans " + messages);
        }
        String accepted = mvc.perform(action(location + "/acceptance", etag, "{\"code\": \"" + code.group(1) + "\"}")
                        .with(broker()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("ACCEPTED"))
                .andExpect(jsonPath("$._links.transfer.href").value(endsWith("/transfer")))
                .andReturn().getResponse().getHeader("ETag");
        return new String[] {location, accepted};
    }

    String[] transferred() throws Exception {
        String[] quote = accepted();
        String etag = mvc.perform(action(quote[0] + "/transfer", quote[1], "{\"comment\": \"Client pressé.\"}")
                        .with(broker()))
                .andExpect(status().isOk())
                .andReturn().getResponse().getHeader("ETag");
        return new String[] {quote[0], etag};
    }

    @Test
    void le_dossier_va_du_courtier_a_l_agent_et_revient_pret_a_emettre() throws Exception {
        String[] quote = accepted();

        String etag = mvc.perform(action(quote[0] + "/transfer", quote[1], "{\"comment\": \"Client pressé.\"}")
                        .with(broker()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("TRANSFERRED"))
                .andExpect(jsonPath("$.transfer.transferredBy").value("courtier"))
                .andExpect(jsonPath("$.transfer.transferredAt").exists())
                .andExpect(jsonPath("$.transfer.comment").value("Client pressé."))
                .andExpect(jsonPath("$.transfer.complementRequested").value(false))
                .andExpect(jsonPath("$.transfer.exchanges", hasSize(0)))
                .andExpect(jsonPath("$._links.transfer").doesNotExist())
                .andReturn().getResponse().getHeader("ETag");

        mvc.perform(get(quote[0]).with(agent()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$._links.requestComplement.href").value(endsWith("/complement-request")))
                .andExpect(jsonPath("$._links.claimTransfer.href").value(endsWith("/transfer-claim")))
                .andExpect(jsonPath("$._links.rejectTransfer.href").value(endsWith("/transfer-rejection")));
        mvc.perform(action(quote[0] + "/transfer-claim", etag, null).with(broker()))
                .andExpect(status().isForbidden());

        etag = mvc.perform(action(quote[0] + "/complement-request", etag, "{\"message\": \"Carte grise ?\"}")
                        .with(agent()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("TRANSFERRED"))
                .andExpect(jsonPath("$.transfer.complementRequested").value(true))
                .andExpect(jsonPath("$.transfer.exchanges[0].kind").value("REQUEST"))
                .andExpect(jsonPath("$.transfer.exchanges[0].by").value("agent"))
                .andExpect(jsonPath("$.transfer.exchanges[0].message").value("Carte grise ?"))
                .andExpect(jsonPath("$._links.claimTransfer").doesNotExist())
                .andExpect(jsonPath("$._links.rejectTransfer").exists())
                .andReturn().getResponse().getHeader("ETag");
        mvc.perform(get(quote[0]).with(broker()))
                .andExpect(jsonPath("$._links.sendComplement.href").value(endsWith("/complement")));

        etag = mvc.perform(action(quote[0] + "/complement", etag, "{\"message\": \"Envoyée par courriel.\"}")
                        .with(broker()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.transfer.complementRequested").value(false))
                .andExpect(jsonPath("$.transfer.exchanges[1].kind").value("RESPONSE"))
                .andExpect(jsonPath("$.transfer.exchanges[1].by").value("courtier"))
                .andReturn().getResponse().getHeader("ETag");

        mvc.perform(action(quote[0] + "/transfer-claim", etag, null).with(agent()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("READY_TO_BIND"))
                .andExpect(jsonPath("$.transfer.claimedBy").value("agent"))
                .andExpect(jsonPath("$.transfer.claimedAt").exists())
                .andExpect(jsonPath("$._links.claimTransfer").doesNotExist());
        mvc.perform(get(quote[0] + "/history").with(agent()))
                .andExpect(jsonPath("$.items[-1].action").value("QUOTE_TRANSFER_CLAIMED"));
    }

    @Test
    void le_controle_final_rend_le_devis_pret_a_emettre() throws Exception {
        String[] quote = accepted();
        mvc.perform(get(quote[0]).with(agent()))
                .andExpect(jsonPath("$._links.finalCheck.href").value(endsWith("/final-check")));
        mvc.perform(action(quote[0] + "/final-check", quote[1], null).with(broker()))
                .andExpect(status().isForbidden());

        mvc.perform(action(quote[0] + "/final-check", quote[1], null).with(agent()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("READY_TO_BIND"))
                .andExpect(jsonPath("$.transfer").doesNotExist())
                .andExpect(jsonPath("$._links.finalCheck").doesNotExist());
        mvc.perform(get(quote[0] + "/history").with(agent()))
                .andExpect(jsonPath("$.items[-1].action").value("QUOTE_FINAL_CHECKED"));
    }

    @Test
    void le_refus_au_nom_de_passe_par_le_meme_point() throws Exception {
        TenantContext.callAs(tenant, () -> adminCodes.define(
                new Actor("sub-awa", "awa", java.util.Set.of("TENANT_ADMIN")), "48213907", null));
        String[] quote = transferred();
        mvc.perform(get(quote[0]).with(admin()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$._links.rejectTransferOnBehalf.href").value(endsWith("/transfer-rejection")))
                .andExpect(jsonPath("$._links.claimTransferOnBehalf.href").value(endsWith("/transfer-claim")))
                .andExpect(jsonPath("$._links.rejectTransfer").doesNotExist());

        mvc.perform(action(quote[0] + "/transfer-rejection", quote[1], """
                        {"reason": "Pièces illisibles.",
                         "onBehalf": {"reason": "Agents souscripteurs absents ce jour", "code": "48213907"}}
                        """).with(admin()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("DECLINED"))
                .andExpect(jsonPath("$.transfer.rejectedBy").value("awa"))
                .andExpect(jsonPath("$.transfer.reason").value("Pièces illisibles."));
    }

    @Test
    void un_motif_vide_rend_400_sous_reason() throws Exception {
        String[] quote = transferred();

        mvc.perform(action(quote[0] + "/transfer-rejection", quote[1], "{\"reason\": \"  \"}").with(agent()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors[0].pointer").value("/reason"));

        mvc.perform(action(quote[0] + "/transfer-rejection", quote[1], "{\"reason\": \"Hors délégation.\"}")
                        .with(agent()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("DECLINED"))
                .andExpect(jsonPath("$.transfer.rejectedBy").value("agent"))
                .andExpect(jsonPath("$.transfer.reason").value("Hors délégation."))
                .andExpect(jsonPath("$._links.update").doesNotExist());
    }

    @Test
    void le_resume_signale_le_complement_demande() throws Exception {
        String[] quote = transferred();
        mvc.perform(get(QUOTES).param("status", "TRANSFERRED").with(agent()))
                .andExpect(jsonPath("$.items", hasSize(1)))
                .andExpect(jsonPath("$.items[0].status").value("TRANSFERRED"))
                .andExpect(jsonPath("$.items[0].complementRequested").doesNotExist());

        mvc.perform(action(quote[0] + "/complement-request", quote[1], "{\"message\": \"Permis ?\"}").with(agent()))
                .andExpect(status().isOk());

        mvc.perform(get(QUOTES).param("status", "TRANSFERRED").with(agent()))
                .andExpect(jsonPath("$.items", hasSize(1)))
                .andExpect(jsonPath("$.items[0].complementRequested").value(true));
        mvc.perform(get(QUOTES).param("status", "READY_TO_BIND").with(agent()))
                .andExpect(jsonPath("$.items", hasSize(0)));
    }
}
