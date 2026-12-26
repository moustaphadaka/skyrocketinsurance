package com.skyrocket.core.docai;

import static com.skyrocket.core.billing.BillingFixtures.AGENT;
import static com.skyrocket.core.billing.BillingFixtures.ANY;
import static com.skyrocket.core.support.TestUsers.user;
import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.hasItem;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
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
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/**
 * Corrections d'un agent dans la console (§7.7) : vérifiées sans effet (contrôles rejoués), gardées dans la décision
 * et pour le jeu d'évaluation (§7.8).
 */
class DocumentCorrectionsTest extends IntegrationTest {

    /** VIN mal lu : des O à la place des zéros (structure invalide, contrôle VIN de sévérité REVIEW). */
    static final String MISREAD_VIN = "VF1RFBOOX56789012";
    static final String VIN = "VF1RFB00X56789012";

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
    private String location;

    @BeforeEach
    void pieceToReview() throws Exception {
        OwnerDatabase.execute("delete from docai.piece_queue");
        fixtures = BillingFixtures.withBank(quotes, box);
        QuoteInput input = new QuoteInput(fixtures.party, PublishedProducts.AUTO, PublishedProducts.AUTO_VERSION,
                "TIERS", List.of(), QuoteFixtures.tiersConakry(), LocalDate.now(ZoneOffset.UTC).plusDays(10));
        Quote created = fixtures.as(() -> quotes.create(AGENT, input));
        fixtures.as(() -> quotes.price(AGENT, created.id(), ANY));
        quote = fixtures.as(() -> quotes.issue(AGENT, created.id(), ANY));
        OwnerDatabase.execute("""
                insert into party.consent (tenant_id, party_id, purpose, granted, channel, recorded_by)
                values ('%s', '%s', 'AUTOMATED_DOCUMENT_PROCESSING', true, 'ASSISTED', 'agent')
                """.formatted(fixtures.tenant, fixtures.party));
        byte[] png = Specimens.png(1200, 760, Specimens.json("VEHICLE_REGISTRATION", "plate", "RC-4521-AB", "vin",
                MISREAD_VIN, "fiscalPower", "7", "ownerName", "DIALLO Mamadou"));
        location = mvc.perform(multipart("/api/v1/quotes/" + quote.id() + "/documents")
                        .part(new MockPart("type", "VEHICLE_REGISTRATION".getBytes(StandardCharsets.UTF_8)))
                        .part(new MockPart("file", "carte-grise.png", png, MediaType.IMAGE_PNG))
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .with(agent()))
                .andReturn().getResponse().getHeader("Location");
        worker.runOnce();
        mvc.perform(get(location).with(agent())).andExpect(jsonPath("$.status").value("TO_REVIEW"));
    }

    JwtRequestPostProcessor agent() {
        return user("agent", fixtures.tenant, "UNDERWRITER");
    }

    private MockHttpServletRequestBuilder checks(String body) {
        return post(location + "/checks").contentType(MediaType.APPLICATION_JSON).content(body)
                .header("Idempotency-Key", UUID.randomUUID().toString()).with(agent());
    }

    private MockHttpServletRequestBuilder decision(String etag, String body) {
        return post(location + "/decision").contentType(MediaType.APPLICATION_JSON).content(body)
                .header("Idempotency-Key", UUID.randomUUID().toString()).header("If-Match", etag).with(agent());
    }

    @Test
    void une_correction_rejoue_les_controles_sans_rien_changer() throws Exception {
        mvc.perform(checks("{\"corrections\": {}}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("TO_REVIEW"))
                .andExpect(jsonPath("$.checks[?(@.code == 'VIN')].outcome").value(hasItem("FAILED")));

        mvc.perform(checks("{\"corrections\": {\"vin\": \"" + VIN + "\"}}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("VALIDATED"))
                .andExpect(jsonPath("$.instruction").doesNotExist())
                .andExpect(jsonPath("$.checks[?(@.code == 'VIN')].outcome").value(hasItem("PASSED")))
                .andExpect(jsonPath("$.checks[?(@.code == 'HUMAN')]").isEmpty());

        mvc.perform(get(location).with(agent()))
                .andExpect(jsonPath("$.status").value("TO_REVIEW"))
                .andExpect(jsonPath("$.version").value(1))
                .andExpect(jsonPath("$.fields[?(@.name == 'vin')].value").value(hasItem(MISREAD_VIN)));
        assertThat(OwnerDatabase.queryForInt("select count(*) from docai.correction")).isZero();
    }

    @Test
    void un_champ_inconnu_est_refuse() throws Exception {
        mvc.perform(checks("{\"corrections\": {\"colour\": \"rouge\"}}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors[0].pointer").value("/corrections/colour"));
        mvc.perform(decision("\"1\"", "{\"decision\": \"VALIDATED\", \"reason\": \"Vu\", \"corrections\": "
                        + "{\"colour\": \"rouge\"}}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors[0].pointer").value("/corrections/colour"));
        assertThat(OwnerDatabase.queryForInt("select count(*) from docai.correction")).isZero();
    }

    @Test
    void une_valeur_trop_longue_est_refusee() throws Exception {
        mvc.perform(checks("{\"corrections\": {\"vin\": \"" + "X".repeat(201) + "\"}}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors[0].pointer").value("/corrections/vin"));
    }

    @Test
    void la_decision_garde_les_corrections_pour_le_jeu_d_evaluation() throws Exception {
        mvc.perform(decision("\"1\"", "{\"decision\": \"VALIDATED\", \"reason\": \"VIN relu sur l'image\", "
                        + "\"corrections\": {\"vin\": \"" + VIN + "\", \"plate\": \"RC-4521-AB\"}}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("VALIDATED"))
                .andExpect(jsonPath("$.fields[?(@.name == 'vin')].value").value(hasItem(VIN)))
                .andExpect(jsonPath("$.fields[?(@.name == 'vin')].confidence").value(hasItem(1.0)))
                .andExpect(jsonPath("$.checks[?(@.code == 'VIN')].outcome").value(hasItem("PASSED")))
                .andExpect(jsonPath("$.checks[?(@.code == 'HUMAN')].outcome").value(hasItem("PASSED")))
                .andExpect(jsonPath("$.corrections.length()").value(1))
                .andExpect(jsonPath("$.corrections[0].field").value("vin"))
                .andExpect(jsonPath("$.corrections[0].before").value(MISREAD_VIN))
                .andExpect(jsonPath("$.corrections[0].after").value(VIN));

        assertThat(OwnerDatabase.queryForInt("select count(*) from docai.correction where tenant_id = '"
                + fixtures.tenant + "' and document_type = 'VEHICLE_REGISTRATION' and field = 'vin' and model_value = '"
                + MISREAD_VIN + "' and corrected_value = '" + VIN + "' and model = 'specimen' and corrected_by = 'agent'"))
                .isEqualTo(1);
    }

    @Test
    void une_decision_concurrente_recoit_412() throws Exception {
        String body = "{\"decision\": \"VALIDATED\", \"reason\": \"Vu\"}";
        mvc.perform(decision("\"1\"", body)).andExpect(status().isOk());
        mvc.perform(decision("\"1\"", body)).andExpect(status().isPreconditionFailed());
    }
}
