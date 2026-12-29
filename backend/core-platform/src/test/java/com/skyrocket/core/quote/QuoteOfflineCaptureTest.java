package com.skyrocket.core.quote;

import static com.skyrocket.core.support.TestUsers.user;
import static org.hamcrest.Matchers.hasSize;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.skyrocket.core.support.IntegrationTest;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.JwtRequestPostProcessor;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/**
 * Devis saisi hors ligne (§8.5) : la date de saisie sur l'appareil est gardée, mais revalidée par le serveur, et un
 * brouillon renvoyé avec la même clé d'idempotence ne crée qu'un devis.
 */
class QuoteOfflineCaptureTest extends IntegrationTest {

    @Autowired
    MockMvc mvc;

    UUID tenant;
    UUID diallo;
    LocalDate effect;

    @BeforeEach
    void tenantWithClient() {
        tenant = QuoteFixtures.tenant();
        diallo = QuoteFixtures.party(tenant, "Mamadou", "Diallo");
        effect = LocalDate.now(ZoneOffset.UTC).plusDays(10);
    }

    JwtRequestPostProcessor agent() {
        return user("agent", tenant, "UNDERWRITER");
    }

    String body(Instant capturedOfflineAt) {
        return """
                {"partyId": "%s", "productCode": "AUTO-PART-GN", "versionNumber": "0.1", "plan": "TIERS", "options": [],
                 "inputs": {"puissanceFiscale": 7, "energie": "ESSENCE", "zone": "CONAKRY", "valeurVenale": 5000000,
                            "antivol": false},
                 "effectiveDate": "%s", "capturedOfflineAt": "%s"}
                """.formatted(diallo, effect, capturedOfflineAt);
    }

    MockHttpServletRequestBuilder create(String key, Instant capturedOfflineAt) {
        return post(QuoteApiTest.QUOTES).contentType(MediaType.APPLICATION_JSON)
                .header("Idempotency-Key", key)
                .content(body(capturedOfflineAt))
                .with(agent());
    }

    static Instant now() {
        return Instant.now().truncatedTo(ChronoUnit.SECONDS);
    }

    @Test
    void un_devis_saisi_hors_ligne_garde_sa_date_de_saisie() throws Exception {
        Instant captured = now().minus(Duration.ofHours(3));

        String location = mvc.perform(create(UUID.randomUUID().toString(), captured))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.capturedOfflineAt").value(captured.toString()))
                .andReturn().getResponse().getHeader("Location");

        mvc.perform(get(location).with(agent()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.capturedOfflineAt").value(captured.toString()));
        mvc.perform(get(location + "/history").with(agent()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].action").value("QUOTE_CREATED"))
                .andExpect(jsonPath("$.items[0].details.capturedOfflineAt").value(captured.toString()));
    }

    @Test
    void un_devis_saisi_en_ligne_n_a_pas_de_date_de_saisie() throws Exception {
        String online = body(now()).replaceAll(",\\s*\"capturedOfflineAt\": \"[^\"]+\"", "");
        mvc.perform(post(QuoteApiTest.QUOTES).contentType(MediaType.APPLICATION_JSON)
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .content(online)
                        .with(agent()))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.capturedOfflineAt").doesNotExist());
    }

    @Test
    void une_date_de_saisie_future_est_refusee() throws Exception {
        mvc.perform(create(UUID.randomUUID().toString(), now().plus(Duration.ofMinutes(10))))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors", hasSize(1)))
                .andExpect(jsonPath("$.errors[0].pointer").value("/capturedOfflineAt"))
                .andExpect(jsonPath("$.errors[0].code").value("IN_THE_FUTURE"));
        // Une horloge d'appareil en avance de quelques minutes reste admise.
        mvc.perform(create(UUID.randomUUID().toString(), now().plus(Duration.ofMinutes(3))))
                .andExpect(status().isCreated());
    }

    @Test
    void une_date_de_saisie_de_plus_de_30_jours_est_refusee() throws Exception {
        mvc.perform(create(UUID.randomUUID().toString(), now().minus(Duration.ofDays(31))))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors[0].pointer").value("/capturedOfflineAt"))
                .andExpect(jsonPath("$.errors[0].code").value("TOO_OLD"));
    }

    @Test
    void le_meme_brouillon_renvoye_ne_cree_qu_un_devis() throws Exception {
        String key = UUID.randomUUID().toString();
        Instant captured = now().minus(Duration.ofHours(1));

        String first = mvc.perform(create(key, captured))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getHeader("Location");
        mvc.perform(create(key, captured))
                .andExpect(status().isCreated())
                .andExpect(header().string("Location", first));

        mvc.perform(get(QuoteApiTest.QUOTES).param("party", diallo.toString()).with(agent()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items", hasSize(1)));
    }
}
