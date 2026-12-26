package com.skyrocket.core.docai;

import static com.skyrocket.core.billing.BillingFixtures.AGENT;
import static com.skyrocket.core.billing.BillingFixtures.ANY;
import static com.skyrocket.core.support.TestUsers.user;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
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
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockPart;
import org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.JwtRequestPostProcessor;
import org.springframework.test.web.servlet.MockMvc;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** File de revue des pièces (§7.7) : pièces à vérifier triées par échéance, délai de la politique du produit. */
class DocumentReviewsTest extends IntegrationTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final String REVIEWS = "/api/v1/document-reviews";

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

    /** Pièce déposée sans consentement au traitement automatisé, donc à vérifier, décidée il y a {@code hours} h. */
    private String toReview(String type, int hours) throws Exception {
        String location = mvc.perform(multipart("/api/v1/quotes/" + quote.id() + "/documents")
                        .part(new MockPart("type", type.getBytes(StandardCharsets.UTF_8)))
                        .part(new MockPart("file", "piece.png", Specimens.png(1200, 760,
                                Specimens.json(type, "surname", "DIALLO")), MediaType.IMAGE_PNG))
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .with(agent()))
                .andReturn().getResponse().getHeader("Location");
        worker.runOnce();
        String id = location.substring(location.lastIndexOf('/') + 1);
        OwnerDatabase.execute("update docai.piece set decided_at = now() - interval '" + hours + " hours' where id = '"
                + id + "'");
        return id;
    }

    private JsonNode reviews(JwtRequestPostProcessor who) throws Exception {
        return JSON.readTree(mvc.perform(get(REVIEWS).with(who)).andExpect(status().isOk()).andReturn()
                .getResponse().getContentAsString());
    }

    @Test
    void la_file_est_triee_par_echeance() throws Exception {
        String recent = toReview("IDENTITY", 1);
        String older = toReview("DRIVING_LICENCE", 10);

        JsonNode items = reviews(agent()).path("items");

        assertThat(items).hasSize(2);
        assertThat(items.get(0).path("pieceId").asString()).isEqualTo(older);
        assertThat(items.get(1).path("pieceId").asString()).isEqualTo(recent);
        JsonNode first = items.get(0);
        assertThat(first.path("quoteId").asString()).isEqualTo(quote.id().toString());
        assertThat(first.path("quoteReference").asString()).isEqualTo(quote.reference());
        assertThat(first.path("partyName").asString()).isNotBlank();
        assertThat(first.path("type").asString()).isEqualTo("DRIVING_LICENCE");
        assertThat(first.path("status").asString()).isEqualTo("TO_REVIEW");
        assertThat(first.path("instruction").asString()).contains("n'a pas consenti");
        assertThat(Duration.between(Instant.parse(first.path("queuedAt").asString()),
                Instant.parse(first.path("dueAt").asString()))).isEqualTo(Duration.ofHours(48));
        assertThat(first.path("overdue").asBoolean()).isFalse();
        assertThat(first.path("_links").path("review").path("href").asString())
                .isEqualTo("/revue-pieces/devis/" + quote.id() + "/pieces/" + older);
    }

    @Test
    void une_piece_en_retard_est_signalee() throws Exception {
        toReview("IDENTITY", 50);

        assertThat(reviews(agent()).path("items").get(0).path("overdue").asBoolean()).isTrue();
    }

    @Test
    void le_courtier_n_a_pas_acces_a_la_file() throws Exception {
        mvc.perform(get(REVIEWS).with(user("courtier", fixtures.tenant, "BROKER"))).andExpect(status().isForbidden());
        mvc.perform(get(REVIEWS).param("kind", "EVERYTHING").with(agent())).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors[0].pointer").value("/kind"));
    }

    @Test
    void la_file_ignore_les_autres_locataires() throws Exception {
        toReview("IDENTITY", 1);

        assertThat(reviews(user("agent", UUID.randomUUID(), "UNDERWRITER")).path("items")).isEmpty();
    }
}
