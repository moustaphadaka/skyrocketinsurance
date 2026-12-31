package com.skyrocket.core.quote;

import static com.skyrocket.core.support.TestUsers.user;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.matchesPattern;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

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
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.JwtRequestPostProcessor;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/** API de l'acceptation (contrat {@code quote.yaml}) : demande du code, saisie, dossier de preuve, limites. */
class QuoteAcceptanceApiTest extends IntegrationTest {

    static final String QUOTES = "/api/v1/quotes";
    static final Pattern CODE = Pattern.compile("\\b(\\d{6})\\b");

    @Autowired
    MockMvc mvc;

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

    static final com.skyrocket.core.common.security.Actor ADMIN =
            new com.skyrocket.core.common.security.Actor("sub-awa", "awa", java.util.Set.of("TENANT_ADMIN"));

    @Autowired
    com.skyrocket.core.org.AdminCodeService adminCodes;

    JwtRequestPostProcessor admin() {
        return user("awa", tenant, "TENANT_ADMIN");
    }

    JwtRequestPostProcessor agent() {
        return user("agent", tenant, "UNDERWRITER");
    }

    static MockHttpServletRequestBuilder json(MockHttpServletRequestBuilder request, String etag, String body) {
        return request.contentType(MediaType.APPLICATION_JSON)
                .header("Idempotency-Key", UUID.randomUUID().toString())
                .header("If-Match", etag)
                .header("User-Agent", "Mozilla/5.0 (Linux; Android 14)")
                .content(body);
    }

    /** Devis émis du client : adresse et ETag. */
    String[] issued() throws Exception {
        String body = """
                {"partyId": "%s", "productCode": "AUTO-PART-GN", "versionNumber": "0.1", "plan": "TIERS", "options": [],
                 "inputs": {"puissanceFiscale": 7, "energie": "ESSENCE", "zone": "CONAKRY", "valeurVenale": 5000000,
                            "antivol": false},
                 "effectiveDate": "%s"}
                """.formatted(diallo, LocalDate.now(ZoneOffset.UTC).plusDays(10));
        String location = mvc.perform(post(QUOTES).contentType(MediaType.APPLICATION_JSON)
                        .header("Idempotency-Key", UUID.randomUUID().toString()).content(body).with(agent()))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getHeader("Location");
        mvc.perform(post(location + "/pricing").header("If-Match", "\"0\"")
                        .header("Idempotency-Key", UUID.randomUUID().toString()).with(agent()))
                .andExpect(status().isOk());
        MockHttpServletResponse issued = mvc.perform(post(location + "/issue").header("If-Match", "\"1\"")
                        .header("Idempotency-Key", UUID.randomUUID().toString()).with(agent()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.acceptanceChannels[0]").value("SMS"))
                .andExpect(jsonPath("$._links.requestAcceptance.href").value(
                        org.hamcrest.Matchers.endsWith("/acceptance-request")))
                .andExpect(jsonPath("$._links.accept").doesNotExist())
                .andExpect(jsonPath("$._links.evidence").doesNotExist())
                .andReturn().getResponse();
        return new String[] {location, issued.getHeader("ETag")};
    }

    String lastCode() throws Exception {
        String messages = mvc.perform(get("/dev/messages").param("recipient", phone))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        Matcher matcher = CODE.matcher(messages);
        if (!matcher.find()) {
            throw new AssertionError("aucun code dans " + messages);
        }
        return matcher.group(1);
    }

    @Test
    void un_devis_s_accepte_par_le_code_recu() throws Exception {
        String[] quote = issued();

        String etag = mvc.perform(json(post(quote[0] + "/acceptance-request"), quote[1], "{\"channel\": \"SMS\"}")
                        .with(agent()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("ISSUED"))
                .andExpect(jsonPath("$.pendingAcceptance.channel").value("SMS"))
                .andExpect(jsonPath("$.pendingAcceptance.recipient").value(phone))
                .andExpect(jsonPath("$.pendingAcceptance.attemptsLeft").value(5))
                .andExpect(jsonPath("$.pendingAcceptance.expiresAt").exists())
                .andExpect(jsonPath("$.pendingAcceptance.resendAfter").exists())
                .andExpect(jsonPath("$._links.accept.href").value(org.hamcrest.Matchers.endsWith("/acceptance")))
                .andExpect(jsonPath("$._links.evidence.href").value(org.hamcrest.Matchers.endsWith("/evidence")))
                .andReturn().getResponse().getHeader("ETag");

        mvc.perform(json(post(quote[0] + "/acceptance"), etag, "{\"code\": \"" + lastCode() + "\"}").with(agent()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("ACCEPTED"))
                .andExpect(jsonPath("$.acceptance.channel").value("SMS"))
                .andExpect(jsonPath("$.acceptance.recipient").value(phone))
                .andExpect(jsonPath("$.acceptance.acceptedBy").value("agent"))
                .andExpect(jsonPath("$.pendingAcceptance").doesNotExist())
                .andExpect(jsonPath("$._links.requestAcceptance").doesNotExist());

        mvc.perform(get(quote[0] + "/evidence").with(agent()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.subjectType").value("QUOTE"))
                .andExpect(jsonPath("$.steps", hasSize(3)))
                .andExpect(jsonPath("$.steps[0].step").value("DOCUMENTS_PRESENTED"))
                .andExpect(jsonPath("$.steps[0].documents[0].kind").value("QUOTE"))
                .andExpect(jsonPath("$.steps[0].documents[0].sha256").value(matchesPattern("[0-9a-f]{64}")))
                .andExpect(jsonPath("$.steps[0].userAgent").value("Mozilla/5.0 (Linux; Android 14)"))
                .andExpect(jsonPath("$.steps[1].step").value("CODE_SENT"))
                .andExpect(jsonPath("$.steps[2].step").value("CONSENT_GIVEN"))
                .andExpect(jsonPath("$.steps[2].actorName").value("agent"))
                .andExpect(jsonPath("$.integrity.verified").value(true))
                .andExpect(jsonPath("$.seal.algorithm").value("Ed25519"))
                .andExpect(jsonPath("$.seal.publicKey").exists());
    }

    @Test
    void un_code_faux_rend_400_sous_code() throws Exception {
        String[] quote = issued();
        String etag = mvc.perform(json(post(quote[0] + "/acceptance-request"), quote[1], "{\"channel\": \"SMS\"}")
                        .with(agent()))
                .andExpect(status().isOk())
                .andReturn().getResponse().getHeader("ETag");
        String wrong = lastCode().equals("000000") ? "111111" : "000000";

        mvc.perform(json(post(quote[0] + "/acceptance"), etag, "{\"code\": \"" + wrong + "\"}").with(agent()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.errors[0].pointer").value("/code"))
                .andExpect(jsonPath("$.errors[0].code").value("INVALID_CODE"))
                .andExpect(jsonPath("$.errors[0].message").value("Code incorrect : encore 4 essais."));
        mvc.perform(get(quote[0]).with(agent()))
                .andExpect(status().isOk())
                .andExpect(header().string("ETag", etag))
                .andExpect(jsonPath("$.pendingAcceptance.attemptsLeft").value(4));
    }

    @Test
    void trop_de_demandes_rend_429_avec_retry_after() throws Exception {
        String[] quote = issued();
        String etag = mvc.perform(json(post(quote[0] + "/acceptance-request"), quote[1], "{\"channel\": \"SMS\"}")
                        .with(agent()))
                .andExpect(status().isOk())
                .andReturn().getResponse().getHeader("ETag");

        mvc.perform(json(post(quote[0] + "/acceptance-request"), etag, "{\"channel\": \"SMS\"}").with(agent()))
                .andExpect(status().isTooManyRequests())
                .andExpect(header().string("Retry-After", matchesPattern("[1-9][0-9]?")))
                .andExpect(jsonPath("$.code").value("TOO_MANY_REQUESTS"))
                .andExpect(jsonPath("$.retryable").value(true))
                .andExpect(jsonPath("$.retryAfterSeconds").isNumber());
    }

    @Test
    void le_dossier_d_un_autre_locataire_est_introuvable() throws Exception {
        String[] quote = issued();
        mvc.perform(json(post(quote[0] + "/acceptance-request"), quote[1], "{\"channel\": \"SMS\"}").with(agent()))
                .andExpect(status().isOk());
        UUID other = QuoteFixtures.tenant();

        mvc.perform(get(quote[0] + "/evidence").with(user("agent", other, "UNDERWRITER")))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("RESOURCE_NOT_FOUND"));
        mvc.perform(json(post(quote[0] + "/acceptance-request"), quote[1], "{\"channel\": \"PIGEON\"}").with(agent()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors[0].pointer").value("/channel"));
    }

    @Test
    void l_acceptation_au_nom_du_client_passe_par_le_meme_point() throws Exception {
        TenantContext.callAs(tenant, () -> adminCodes.define(ADMIN, "48213907", null));
        String[] quote = issued();
        mvc.perform(get(quote[0]).with(admin()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$._links.acceptOnBehalf.href").value(org.hamcrest.Matchers.endsWith("/acceptance")));

        mvc.perform(json(post(quote[0] + "/acceptance"), quote[1],
                        "{\"onBehalf\": {\"reason\": \"Accord donné au guichet par le client\", \"code\": \"48213907\"}}")
                        .with(admin()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("ACCEPTED"))
                .andExpect(jsonPath("$.acceptance.method").value("ADMIN_ON_BEHALF"))
                .andExpect(jsonPath("$.acceptance.acceptedBy").value("awa"))
                .andExpect(jsonPath("$.acceptance.onBehalfReason").value("Accord donné au guichet par le client"))
                .andExpect(jsonPath("$.acceptance.channel").doesNotExist());
    }

    @Test
    void la_reponse_d_erreur_ne_contient_pas_le_code() throws Exception {
        TenantContext.callAs(tenant, () -> adminCodes.define(ADMIN, "48213907", null));
        String[] quote = issued();

        String body = mvc.perform(json(post(quote[0] + "/acceptance"), quote[1],
                        "{\"onBehalf\": {\"reason\": \"Accord donné au guichet par le client\", \"code\": \"90817263\"}}")
                        .with(admin()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors[0].pointer").value("/onBehalf/code"))
                .andReturn().getResponse().getContentAsString();

        org.assertj.core.api.Assertions.assertThat(body).doesNotContain("90817263");
    }
}
