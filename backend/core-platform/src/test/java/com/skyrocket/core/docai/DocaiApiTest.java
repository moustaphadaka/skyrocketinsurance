package com.skyrocket.core.docai;

import static com.skyrocket.core.billing.BillingFixtures.AGENT;
import static com.skyrocket.core.billing.BillingFixtures.ANY;
import static com.skyrocket.core.support.TestUsers.user;
import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.startsWith;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.skyrocket.core.billing.BillingFixtures;
import com.skyrocket.core.messaging.internal.MemoryMessageBox;
import com.skyrocket.core.product.studio.PublishedProducts;
import com.skyrocket.core.quote.Quote;
import com.skyrocket.core.quote.QuoteFixtures;
import com.skyrocket.core.quote.QuoteInput;
import com.skyrocket.core.quote.QuoteService;
import com.skyrocket.core.support.IntegrationTest;
import com.skyrocket.core.support.OwnerDatabase;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockPart;
import org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.JwtRequestPostProcessor;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Pièces du dossier par l'API (contrat {@code docai.yaml}) : liste, dépôt, lecture, décision d'un agent. */
class DocaiApiTest extends IntegrationTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    @Autowired
    MockMvc mvc;

    @Autowired
    QuoteService quotes;

    @Autowired
    MemoryMessageBox box;

    @Autowired
    DocaiWorker worker;

    private BillingFixtures fixtures;
    private Quote quote;

    @BeforeEach
    void dossier() {
        OwnerDatabase.execute("delete from docai.piece_queue");
        fixtures = BillingFixtures.withBank(quotes, box);
        QuoteInput input = new QuoteInput(fixtures.party, PublishedProducts.AUTO, PublishedProducts.AUTO_VERSION,
                "TIERS", List.of(), QuoteFixtures.tiersConakry(), LocalDate.now(ZoneOffset.UTC).plusDays(10));
        Quote created = fixtures.as(() -> quotes.create(AGENT, input));
        fixtures.as(() -> quotes.price(AGENT, created.id(), ANY));
        quote = fixtures.as(() -> quotes.issue(AGENT, created.id(), ANY));
    }

    JwtRequestPostProcessor agent() {
        return user("agent", fixtures.tenant, "UNDERWRITER");
    }

    JwtRequestPostProcessor broker() {
        return user("courtier", fixtures.tenant, "BROKER");
    }

    private String documents() {
        return "/api/v1/quotes/" + quote.id() + "/documents";
    }

    private void consent() {
        OwnerDatabase.execute("""
                insert into party.consent (tenant_id, party_id, purpose, granted, channel, recorded_by)
                values ('%s', '%s', 'AUTOMATED_DOCUMENT_PROCESSING', true, 'ASSISTED', 'agent')
                """.formatted(fixtures.tenant, fixtures.party));
    }

    private static byte[] identity() {
        return Specimens.png(1200, 760, Specimens.json("IDENTITY", "documentKind", "NATIONAL_ID", "surname",
                "DIALLO", "givenNames", "MAMADOU", "birthDate", "1985-03-12", "documentNumber", "GN1234567",
                "expiryDate", "2031-06-30"));
    }

    private MvcResult upload(JwtRequestPostProcessor who, String type, byte[] png) throws Exception {
        return mvc.perform(multipart(documents())
                        .part(new MockPart("type", type.getBytes(StandardCharsets.UTF_8)))
                        .part(new MockPart("file", "cni.png", png, MediaType.IMAGE_PNG))
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .with(who))
                .andReturn();
    }

    private MockHttpServletRequestBuilder decide(String location, String etag, String body) {
        MockHttpServletRequestBuilder request = post(location + "/decision")
                .contentType(MediaType.APPLICATION_JSON)
                .content(body)
                .header("Idempotency-Key", UUID.randomUUID().toString());
        return etag == null ? request : request.header("If-Match", etag);
    }

    /** Pièce d'identité déposée sans consentement au traitement automatisé : à vérifier par un agent. */
    private String pieceToReview() throws Exception {
        MvcResult uploaded = upload(agent(), "IDENTITY", identity());
        assertThat(uploaded.getResponse().getStatus()).isEqualTo(202);
        worker.runOnce();
        return uploaded.getResponse().getHeader("Location");
    }

    @Test
    void liste_les_pieces_du_devis() throws Exception {
        mvc.perform(get(documents()).with(agent()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.policy.code").value("AUTO-TEST"))
                .andExpect(jsonPath("$.policy.version").value("2026.1"))
                .andExpect(jsonPath("$.complete").value(false))
                .andExpect(jsonPath("$.requirements[0].type").value("IDENTITY"))
                .andExpect(jsonPath("$.requirements[0].label").value("Pièce d'identité"))
                .andExpect(jsonPath("$.requirements[0].required").value(true))
                .andExpect(jsonPath("$.requirements[0].piece").doesNotExist());
    }

    @Test
    void depose_une_piece_et_la_lit() throws Exception {
        consent();
        MvcResult uploaded = upload(agent(), "IDENTITY", identity());

        assertThat(uploaded.getResponse().getStatus()).isEqualTo(202);
        String location = uploaded.getResponse().getHeader("Location");
        assertThat(location).startsWith(documents() + "/");
        assertThat(uploaded.getResponse().getHeader("ETag")).isEqualTo("\"0\"");
        JsonNode pending = JSON.readTree(uploaded.getResponse().getContentAsString());
        assertThat(pending.path("status").asString()).isEqualTo("PENDING");
        assertThat(pending.path("type").asString()).isEqualTo("IDENTITY");
        assertThat(pending.path("fileName").asString()).isEqualTo("cni.png");
        assertThat(pending.path("mediaType").asString()).isEqualTo("image/png");

        worker.runOnce();

        mvc.perform(get(location).with(agent()))
                .andExpect(status().isOk())
                .andExpect(header().string("ETag", "\"1\""))
                .andExpect(jsonPath("$.status").value("VALIDATED"))
                .andExpect(jsonPath("$.decidedBy").value("docai"))
                .andExpect(jsonPath("$.fields[?(@.name == 'surname')].value").value(hasItem("DIALLO")))
                .andExpect(jsonPath("$.fields[?(@.name == 'surname')].box.width").value(hasItem(300)))
                .andExpect(jsonPath("$.checks[*].code").value(hasItem("NAME")))
                .andExpect(jsonPath("$._links.self.href").value(location))
                .andExpect(jsonPath("$._links.decide").doesNotExist());
        mvc.perform(get(documents()).with(agent()))
                .andExpect(jsonPath("$.requirements[0].piece.status").value("VALIDATED"));
    }

    @Test
    void l_agent_force_une_piece_a_verifier_avec_un_motif() throws Exception {
        String location = pieceToReview();
        mvc.perform(get(location).with(agent()))
                .andExpect(jsonPath("$.status").value("TO_REVIEW"))
                .andExpect(jsonPath("$._links.decide.href").value(location + "/decision"));

        mvc.perform(decide(location, null, "{\"decision\": \"VALIDATED\", \"reason\": \"Vérifiée\"}").with(agent()))
                .andExpect(status().isPreconditionRequired());
        mvc.perform(decide(location, "\"1\"", """
                        {"decision": "VALIDATED", "reason": "Pièce vérifiée sur l'original présenté en agence"}""")
                        .with(agent()))
                .andExpect(status().isOk())
                .andExpect(header().string("ETag", "\"2\""))
                .andExpect(jsonPath("$.status").value("VALIDATED"))
                .andExpect(jsonPath("$.decidedBy").value("agent"))
                .andExpect(jsonPath("$.reason").value("Pièce vérifiée sur l'original présenté en agence"))
                .andExpect(jsonPath("$.checks[*].code").value(hasItem("HUMAN")))
                .andExpect(jsonPath("$._links.decide").doesNotExist());

        assertThat(QuoteFixtures.tasks(fixtures.tenant)).anyMatch(task -> task.startsWith("DOCUMENT_REVIEW COMPLETED VALIDATED"));
        assertThat(QuoteFixtures.auditActions(fixtures.tenant)).contains("document.decided:" + quote.reference());
        mvc.perform(decide(location, "\"2\"", "{\"decision\": \"REJECTED\", \"reason\": \"Erreur\"}").with(agent()))
                .andExpect(status().isConflict());
    }

    @Test
    void le_motif_est_obligatoire() throws Exception {
        String location = pieceToReview();

        mvc.perform(decide(location, "\"1\"", "{\"decision\": \"REJECTED\", \"reason\": \" \"}").with(agent()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors[0].pointer").value("/reason"));
        mvc.perform(decide(location, "\"1\"", "{\"decision\": \"PENDING\", \"reason\": \"Non\"}").with(agent()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors[0].pointer").value("/decision"));
    }

    @Test
    void un_courtier_ne_decide_pas() throws Exception {
        String location = pieceToReview();

        mvc.perform(get(location).with(broker()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$._links.decide").doesNotExist());
        mvc.perform(decide(location, "\"1\"", "{\"decision\": \"VALIDATED\", \"reason\": \"Vu\"}").with(broker()))
                .andExpect(status().isForbidden());
    }

    @Test
    void une_piece_d_un_autre_locataire_est_introuvable() throws Exception {
        String location = pieceToReview();
        JwtRequestPostProcessor stranger = user("agent", UUID.randomUUID(), "UNDERWRITER");

        mvc.perform(get(location).with(stranger)).andExpect(status().isNotFound());
        mvc.perform(get(documents()).with(stranger)).andExpect(status().isNotFound());
        mvc.perform(get(documents() + "/" + UUID.randomUUID()).with(agent())).andExpect(status().isNotFound());
    }

    @Test
    void l_image_de_revue_est_le_jpeg_normalise() throws Exception {
        String location = pieceToReview();

        MvcResult image = mvc.perform(get(location + "/image").with(agent())).andReturn();

        assertThat(image.getResponse().getStatus()).isEqualTo(200);
        assertThat(image.getResponse().getContentType()).isEqualTo("image/jpeg");
        assertThat(image.getResponse().getHeader("Cache-Control")).contains("no-store");
        assertThat(image.getResponse().getHeader("X-Content-Type-Options")).isEqualTo("nosniff");
        assertThat(image.getResponse().getHeader("Content-Disposition"))
                .isEqualTo("inline; filename=\"piece-identity.jpg\"");
        BufferedImage decoded = ImageIO.read(new ByteArrayInputStream(image.getResponse().getContentAsByteArray()));
        assertThat(decoded.getWidth()).isEqualTo(1200);
        assertThat(decoded.getHeight()).isEqualTo(760);
    }

    @Test
    void le_courtier_ne_voit_pas_l_image() throws Exception {
        String location = pieceToReview();

        mvc.perform(get(location + "/image").with(broker())).andExpect(status().isForbidden());
        mvc.perform(get(location + "/image").with(user("agent", UUID.randomUUID(), "UNDERWRITER")))
                .andExpect(status().isNotFound());
    }

    @Test
    void une_piece_indecodable_n_a_pas_d_image() throws Exception {
        MvcResult uploaded = upload(agent(), "IDENTITY", new byte[] {1, 2, 3, 4});
        worker.runOnce();

        mvc.perform(get(uploaded.getResponse().getHeader("Location") + "/image").with(agent()))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.detail").value("Image de la pièce indisponible."));
    }

    @Test
    void la_lecture_de_l_image_est_journalisee() throws Exception {
        String location = pieceToReview();

        mvc.perform(get(location + "/image").with(agent())).andExpect(status().isOk());

        assertThat(OwnerDatabase.queryForInt("select count(*) from audit.entry where tenant_id = '" + fixtures.tenant
                + "' and action = 'document.viewed' and details ->> 'type' = 'IDENTITY'")).isEqualTo(1);
    }

    @Test
    void un_fichier_non_pris_en_charge_est_refuse() throws Exception {
        MvcResult refused = mvc.perform(multipart(documents())
                        .part(new MockPart("type", "IDENTITY".getBytes(StandardCharsets.UTF_8)))
                        .part(new MockPart("file", "cni.gif", new byte[] {'G', 'I', 'F'}, MediaType.IMAGE_GIF))
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .with(agent()))
                .andReturn();

        assertThat(refused.getResponse().getStatus()).isEqualTo(400);
        assertThat(JSON.readTree(refused.getResponse().getContentAsString()).path("errors").get(0).path("pointer")
                .asString()).isEqualTo("/file");
    }

    @Test
    void l_idempotence_d_un_depot_porte_sur_le_fichier() throws Exception {
        String key = UUID.randomUUID().toString();
        byte[] first = identity();
        byte[] other = Specimens.png(1200, 760, Specimens.json("IDENTITY", "surname", "BAH"));

        int created = mvc.perform(multipart(documents())
                        .part(new MockPart("type", "IDENTITY".getBytes(StandardCharsets.UTF_8)))
                        .part(new MockPart("file", "cni.png", first, MediaType.IMAGE_PNG))
                        .header("Idempotency-Key", key).with(agent()))
                .andReturn().getResponse().getStatus();
        int replayed = mvc.perform(multipart(documents())
                        .part(new MockPart("type", "IDENTITY".getBytes(StandardCharsets.UTF_8)))
                        .part(new MockPart("file", "cni.png", first, MediaType.IMAGE_PNG))
                        .header("Idempotency-Key", key).with(agent()))
                .andReturn().getResponse().getStatus();
        int reused = mvc.perform(multipart(documents())
                        .part(new MockPart("type", "IDENTITY".getBytes(StandardCharsets.UTF_8)))
                        .part(new MockPart("file", "cni.png", other, MediaType.IMAGE_PNG))
                        .header("Idempotency-Key", key).with(agent()))
                .andReturn().getResponse().getStatus();

        assertThat(created).isEqualTo(202);
        assertThat(replayed).isEqualTo(202);
        assertThat(reused).isEqualTo(422);
        assertThat(OwnerDatabase.queryForInt("select count(*) from docai.piece where tenant_id = '" + fixtures.tenant
                + "' and quote_number = '" + quote.number() + "'")).isEqualTo(1);
    }

    @Test
    void le_contrat_d_api_decrit_les_reponses() throws Exception {
        String contract = mvc.perform(get("/openapi/docai.json")).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        JsonNode paths = JSON.readTree(contract).path("paths");
        JsonNode list = paths.path("/api/v1/quotes/{id}/documents");
        JsonNode piece = paths.path("/api/v1/quotes/{id}/documents/{pieceId}");
        JsonNode decision = paths.path("/api/v1/quotes/{id}/documents/{pieceId}/decision");

        assertThat(list.path("get").path("operationId").asString()).isEqualTo("getQuoteDocuments");
        assertThat(list.path("post").path("operationId").asString()).isEqualTo("uploadQuoteDocument");
        assertThat(list.path("post").path("requestBody").path("content").has("multipart/form-data")).isTrue();
        assertThat(list.path("post").path("responses").propertyNames()).contains("202", "400", "403", "404", "409");
        assertThat(piece.path("get").path("operationId").asString()).isEqualTo("getQuoteDocument");
        assertThat(decision.path("post").path("operationId").asString()).isEqualTo("decideQuoteDocument");
        assertThat(decision.path("post").path("responses").propertyNames())
                .contains("200", "400", "403", "404", "409", "412", "428");
        mvc.perform(get(documents()).with(agent()))
                .andExpect(header().string("Content-Type", startsWith("application/json")));
    }
}
