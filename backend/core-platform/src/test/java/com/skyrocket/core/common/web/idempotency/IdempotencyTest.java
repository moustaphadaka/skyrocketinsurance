package com.skyrocket.core.common.web.idempotency;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.skyrocket.core.support.IntegrationTest;
import com.skyrocket.core.support.OwnerDatabase;
import java.net.URI;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.JwtRequestPostProcessor;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

@Import(IdempotencyTest.EchoController.class)
class IdempotencyTest extends IntegrationTest {

    static final UUID TENANT_A = UUID.fromString("0193f6d0-0000-7000-8000-0000000000d1");
    static final UUID TENANT_B = UUID.fromString("0193f6d0-0000-7000-8000-0000000000d2");
    static final String ECHO = "/api/v1/test/echo";

    /** Route de test : compte ses appels ; {@code fail} simule une panne, {@code hold} une requête longue. */
    @RestController
    static class EchoController {

        final AtomicInteger calls = new AtomicInteger();
        final CountDownLatch entered = new CountDownLatch(1);
        final CountDownLatch release = new CountDownLatch(1);

        @PostMapping(ECHO)
        ResponseEntity<Map<String, Object>> echo(@RequestBody Map<String, Object> body) throws InterruptedException {
            int call = calls.incrementAndGet();
            if (Boolean.TRUE.equals(body.get("fail"))) {
                throw new IllegalStateException("panne simulée");
            }
            if (Boolean.TRUE.equals(body.get("hold"))) {
                entered.countDown();
                release.await(10, TimeUnit.SECONDS);
            }
            return ResponseEntity.created(URI.create(ECHO + "/" + call))
                    .eTag("\"0\"")
                    .body(Map.of("call", call, "echo", body));
        }
    }

    @Autowired
    MockMvc mvc;

    @Autowired
    EchoController echo;

    @BeforeEach
    void tenants() {
        OwnerDatabase.execute(
                """
                insert into org.tenant (id, code, name) values
                  ('%1$s', 'IDEM-A', 'Idempotence A'), ('%2$s', 'IDEM-B', 'Idempotence B')
                on conflict do nothing
                """.formatted(TENANT_A, TENANT_B));
    }

    static JwtRequestPostProcessor userOf(UUID tenant) {
        return jwt().jwt(token -> token.claim("tenant_id", tenant.toString()));
    }

    static MockHttpServletRequestBuilder echoRequest(UUID tenant, String key, String body) {
        MockHttpServletRequestBuilder request = post(ECHO)
                .with(userOf(tenant))
                .contentType(MediaType.APPLICATION_JSON)
                .content(body);
        return key == null ? request : request.header("Idempotency-Key", key);
    }

    static String newKey() {
        return UUID.randomUUID().toString();
    }

    @Test
    void sans_cle_le_post_est_refuse_sans_appeler_le_traitement() throws Exception {
        int before = echo.calls.get();

        mvc.perform(echoRequest(TENANT_A, null, "{\"montant\": 100}"))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentTypeCompatibleWith("application/problem+json"))
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.errors[0].pointer").value("/headers/Idempotency-Key"))
                .andExpect(jsonPath("$.errors[0].code").value("REQUIRED"));

        assertThat(echo.calls.get()).isEqualTo(before);
    }

    @Test
    void une_cle_trop_longue_est_refusee() throws Exception {
        mvc.perform(echoRequest(TENANT_A, "k".repeat(256), "{}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors[0].pointer").value("/headers/Idempotency-Key"))
                .andExpect(jsonPath("$.errors[0].code").value("INVALID_FORMAT"));
    }

    @Test
    void la_meme_requete_rejouee_rend_la_meme_reponse_sans_retraitement() throws Exception {
        String key = newKey();
        int before = echo.calls.get();

        MvcResult first = mvc.perform(echoRequest(TENANT_A, key, "{\"montant\": 100}"))
                .andExpect(status().isCreated())
                .andReturn();
        MvcResult second = mvc.perform(echoRequest(TENANT_A, key, "{\"montant\": 100}"))
                .andExpect(status().isCreated())
                .andReturn();

        assertThat(echo.calls.get()).isEqualTo(before + 1);
        assertThat(second.getResponse().getContentAsString())
                .isEqualTo(first.getResponse().getContentAsString());
        assertThat(second.getResponse().getHeader("Location"))
                .isEqualTo(first.getResponse().getHeader("Location"))
                .isNotNull();
        assertThat(second.getResponse().getHeader("ETag")).isEqualTo("\"0\"");
        assertThat(second.getResponse().getContentType()).startsWith(MediaType.APPLICATION_JSON_VALUE);
    }

    @Test
    void la_meme_cle_avec_un_autre_corps_est_refusee_en_422() throws Exception {
        String key = newKey();
        mvc.perform(echoRequest(TENANT_A, key, "{\"montant\": 100}")).andExpect(status().isCreated());
        int before = echo.calls.get();

        mvc.perform(echoRequest(TENANT_A, key, "{\"montant\": 200}"))
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("IDEMPOTENCY_KEY_REUSED"))
                .andExpect(jsonPath("$.retryable").value(false));

        assertThat(echo.calls.get()).isEqualTo(before);
    }

    @Test
    void la_cle_d_un_autre_utilisateur_du_locataire_ne_rend_pas_sa_reponse() throws Exception {
        String key = newKey();
        mvc.perform(post(ECHO)
                        .with(jwt().jwt(token -> token.subject("alice").claim("tenant_id", TENANT_A.toString())))
                        .header("Idempotency-Key", key)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"montant\": 100}"))
                .andExpect(status().isCreated());
        int before = echo.calls.get();

        mvc.perform(post(ECHO)
                        .with(jwt().jwt(token -> token.subject("bob").claim("tenant_id", TENANT_A.toString())))
                        .header("Idempotency-Key", key)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"montant\": 100}"))
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("IDEMPOTENCY_KEY_REUSED"));

        assertThat(echo.calls.get()).isEqualTo(before);
    }

    @Test
    void la_meme_cle_chez_un_autre_locataire_est_independante() throws Exception {
        String key = newKey();
        int before = echo.calls.get();

        mvc.perform(echoRequest(TENANT_A, key, "{\"montant\": 100}")).andExpect(status().isCreated());
        mvc.perform(echoRequest(TENANT_B, key, "{\"montant\": 200}")).andExpect(status().isCreated());

        assertThat(echo.calls.get()).isEqualTo(before + 2);
    }

    @Test
    void une_reponse_5xx_n_est_pas_conservee() throws Exception {
        String key = newKey();
        int before = echo.calls.get();

        mvc.perform(echoRequest(TENANT_A, key, "{\"fail\": true}")).andExpect(status().isInternalServerError());
        mvc.perform(echoRequest(TENANT_A, key, "{\"fail\": true}")).andExpect(status().isInternalServerError());

        assertThat(echo.calls.get()).isEqualTo(before + 2);
    }

    @Test
    void une_cle_de_plus_de_72_heures_est_traitee_comme_nouvelle() throws Exception {
        String key = newKey();
        mvc.perform(echoRequest(TENANT_A, key, "{\"montant\": 100}")).andExpect(status().isCreated());
        OwnerDatabase.execute("update common.idempotency_record set created_at = now() - interval '73 hours'"
                + " where tenant_id = '" + TENANT_A + "' and key = '" + key + "'");
        int before = echo.calls.get();

        mvc.perform(echoRequest(TENANT_A, key, "{\"montant\": 200}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.echo.montant").value(200));

        assertThat(echo.calls.get()).isEqualTo(before + 1);
    }

    @Test
    void les_reponses_de_plus_de_72_heures_du_locataire_sont_effacees() throws Exception {
        String old = newKey();
        OwnerDatabase.execute(
                "insert into common.idempotency_record (tenant_id, key, request_hash, status, created_at) values ('"
                        + TENANT_A + "', '" + old + "', 'empreinte', 201, now() - interval '73 hours')");

        mvc.perform(echoRequest(TENANT_A, newKey(), "{}")).andExpect(status().isCreated());

        try (var connection = OwnerDatabase.connect();
                var statement =
                        connection.prepareStatement("select count(*) from common.idempotency_record where key = ?")) {
            statement.setString(1, old);
            try (var rows = statement.executeQuery()) {
                rows.next();
                assertThat(rows.getInt(1)).isZero();
            }
        }
    }

    @Test
    void une_requete_encore_en_cours_avec_la_meme_cle_donne_409_reessayable() throws Exception {
        String key = newKey();
        CompletableFuture<MvcResult> first = CompletableFuture.supplyAsync(() -> {
            try {
                return mvc.perform(echoRequest(TENANT_A, key, "{\"hold\": true}")).andReturn();
            } catch (Exception e) {
                throw new IllegalStateException(e);
            }
        });
        assertThat(echo.entered.await(10, TimeUnit.SECONDS)).isTrue();

        try {
            mvc.perform(echoRequest(TENANT_A, key, "{\"hold\": true}"))
                    .andExpect(status().isConflict())
                    .andExpect(jsonPath("$.code").value("IDEMPOTENCY_KEY_IN_USE"))
                    .andExpect(jsonPath("$.retryable").value(true))
                    .andExpect(header().exists("Retry-After"));
        } finally {
            echo.release.countDown();
        }

        assertThat(first.get(10, TimeUnit.SECONDS).getResponse().getStatus()).isEqualTo(201);
    }

    @Test
    void une_reservation_abandonnee_depuis_plus_de_5_minutes_est_reprise() throws Exception {
        String key = newKey();
        OwnerDatabase.execute(
                "insert into common.idempotency_record (tenant_id, key, request_hash, status, created_at) values ('"
                        + TENANT_A + "', '" + key + "', 'empreinte-d-une-requete-interrompue', 0,"
                        + " now() - interval '6 minutes')");
        int before = echo.calls.get();

        mvc.perform(echoRequest(TENANT_A, key, "{\"montant\": 100}")).andExpect(status().isCreated());

        assertThat(echo.calls.get()).isEqualTo(before + 1);
    }

    @Test
    void sans_jeton_le_post_reste_refuse_en_401() throws Exception {
        mvc.perform(post(ECHO).contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void l_empreinte_de_la_requete_ignore_le_code_de_l_administrateur() {
        String withCode = "{\"comment\":\"ok\",\"onBehalf\":{\"reason\":\"motif valable\",\"code\":\"%s\"}}";
        org.springframework.mock.web.MockHttpServletRequest request =
                new org.springframework.mock.web.MockHttpServletRequest("POST", "/api/v1/quotes/x/acceptance");

        String first = IdempotencyFilter.requestHash(request, withCode.formatted("48213907").getBytes());
        String second = IdempotencyFilter.requestHash(request, withCode.formatted("11111111").getBytes());
        String otherReason = IdempotencyFilter.requestHash(request,
                withCode.replace("motif valable", "autre motif").formatted("48213907").getBytes());
        String unreadable = IdempotencyFilter.requestHash(request, "{\"onBehalf\": ".getBytes());

        assertThat(first).isEqualTo(second);
        assertThat(first).isNotEqualTo(otherReason);
        assertThat(unreadable).hasSize(64);
    }
}
