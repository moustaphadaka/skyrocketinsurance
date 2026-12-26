package com.skyrocket.core.docai;

import static com.skyrocket.core.billing.BillingFixtures.AGENT;
import static com.skyrocket.core.billing.BillingFixtures.ANY;
import static com.skyrocket.core.support.TestUsers.user;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.skyrocket.core.billing.BillingFixtures;
import com.skyrocket.core.docai.policy.DecisionPolicies;
import com.skyrocket.core.docai.policy.DecisionPolicy;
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
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockPart;
import org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.JwtRequestPostProcessor;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Audit par échantillonnage des validations automatiques (§7.8) : tirage, tâche, confirmation ou infirmation. */
class DocumentAuditTest extends IntegrationTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    @Autowired
    MockMvc mvc;

    @Autowired
    QuoteService quotes;

    @Autowired
    MemoryMessageBox box;

    @Autowired
    DocaiWorker worker;

    @MockitoSpyBean
    DecisionPolicies policies;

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
        OwnerDatabase.execute("""
                insert into party.consent (tenant_id, party_id, purpose, granted, channel, recorded_by)
                values ('%s', '%s', 'AUTOMATED_DOCUMENT_PROCESSING', true, 'ASSISTED', 'agent')
                """.formatted(fixtures.tenant, fixtures.party));
        auditRate(1);
    }

    @SuppressWarnings("unchecked")
    private void auditRate(double rate) {
        doAnswer(call -> ((Optional<DecisionPolicy>) call.callRealMethod()).map(policy -> new DecisionPolicy(
                policy.code(), policy.version(), policy.products(), policy.plateQuestion(),
                policy.fiscalPowerVariable(), policy.documents(), policy.reviewDelay(), rate)))
                .when(policies).forProduct(any());
    }

    JwtRequestPostProcessor agent() {
        return user("agent", fixtures.tenant, "UNDERWRITER");
    }

    /** Pièce d'identité conforme, validée automatiquement. */
    private String validated() throws Exception {
        byte[] png = Specimens.png(1200, 760, Specimens.json("IDENTITY", "documentKind", "NATIONAL_ID", "surname",
                "DIALLO", "givenNames", "MAMADOU", "birthDate", "1985-03-12", "documentNumber", "GN1234567",
                "expiryDate", "2031-06-30"));
        String location = mvc.perform(multipart("/api/v1/quotes/" + quote.id() + "/documents")
                        .part(new MockPart("type", "IDENTITY".getBytes(StandardCharsets.UTF_8)))
                        .part(new MockPart("file", "cni.png", png, MediaType.IMAGE_PNG))
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .with(agent()))
                .andReturn().getResponse().getHeader("Location");
        worker.runOnce();
        mvc.perform(get(location).with(agent())).andExpect(jsonPath("$.status").value("VALIDATED"));
        return location;
    }

    private MockHttpServletRequestBuilder audit(String location, String outcome, JwtRequestPostProcessor who) {
        return post(location + "/audit").contentType(MediaType.APPLICATION_JSON)
                .content("{\"outcome\": \"" + outcome + "\", \"reason\": \"Photo d'une autre personne\"}")
                .header("Idempotency-Key", UUID.randomUUID().toString()).header("If-Match", "\"1\"").with(who);
    }

    private List<String> auditTasks() {
        return QuoteFixtures.tasks(fixtures.tenant).stream().filter(t -> t.startsWith("DOCUMENT_AUDIT")).toList();
    }

    @Test
    void une_validation_echantillonnee_ouvre_un_audit() throws Exception {
        String location = validated();
        String pieceId = location.substring(location.lastIndexOf('/') + 1);

        mvc.perform(get(location).with(agent()))
                .andExpect(jsonPath("$.audit.status").value("SAMPLED"))
                .andExpect(jsonPath("$._links.audit.href").value(location + "/audit"));
        assertThat(auditTasks()).singleElement().asString()
                .isEqualTo("DOCUMENT_AUDIT OPEN - UNDERWRITER /revue-pieces/devis/" + quote.id() + "/pieces/" + pieceId);
        JsonNode items = JSON.readTree(mvc.perform(get("/api/v1/document-reviews").param("kind", "AUDIT")
                .with(agent())).andReturn().getResponse().getContentAsString()).path("items");
        assertThat(items).hasSize(1);
        assertThat(items.get(0).path("status").asString()).isEqualTo("VALIDATED");
        assertThat(Duration.between(Instant.parse(items.get(0).path("queuedAt").asString()),
                Instant.parse(items.get(0).path("dueAt").asString()))).isEqualTo(Duration.ofDays(7));
        assertThat(JSON.readTree(mvc.perform(get("/api/v1/document-reviews").with(agent())).andReturn()
                .getResponse().getContentAsString()).path("items")).isEmpty();
    }

    @Test
    void une_piece_remplacee_quitte_la_file_d_audit() throws Exception {
        validated();
        auditRate(0);
        validated();

        JsonNode items = JSON.readTree(mvc.perform(get("/api/v1/document-reviews").param("kind", "AUDIT")
                .with(agent())).andReturn().getResponse().getContentAsString()).path("items");
        assertThat(items).isEmpty();
        assertThat(auditTasks()).allSatisfy(task -> assertThat(task).startsWith("DOCUMENT_AUDIT COMPLETED"));
    }

    @Test
    void sans_taux_aucun_audit() throws Exception {
        auditRate(0);

        String location = validated();

        mvc.perform(get(location).with(agent()))
                .andExpect(jsonPath("$.audit").doesNotExist())
                .andExpect(jsonPath("$._links.audit").doesNotExist());
        assertThat(auditTasks()).isEmpty();
    }

    @Test
    void confirmer_ferme_l_audit() throws Exception {
        String location = validated();

        mvc.perform(audit(location, "CONFIRMED", agent()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("VALIDATED"))
                .andExpect(jsonPath("$.audit.status").value("CONFIRMED"))
                .andExpect(jsonPath("$.audit.auditedBy").value("agent"))
                .andExpect(jsonPath("$.audit.reason").value("Photo d'une autre personne"))
                .andExpect(jsonPath("$._links.audit").doesNotExist());
        assertThat(auditTasks()).singleElement().asString().startsWith("DOCUMENT_AUDIT COMPLETED CONFIRMED");
        assertThat(QuoteFixtures.auditActions(fixtures.tenant)).contains("document.audited:" + quote.reference());
    }

    @Test
    void infirmer_avant_l_emission_refuse_la_piece() throws Exception {
        String location = validated();

        mvc.perform(audit(location, "OVERTURNED", agent()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("REJECTED"))
                .andExpect(jsonPath("$.audit.status").value("OVERTURNED"))
                .andExpect(jsonPath("$.audit.afterIssue").value(false))
                .andExpect(jsonPath("$.instruction")
                        .value("Refusée à l'audit par agent : Photo d'une autre personne"));
        mvc.perform(get("/api/v1/quotes/" + quote.id() + "/documents").with(agent()))
                .andExpect(jsonPath("$.complete").value(false));
        assertThat(auditTasks()).singleElement().asString().startsWith("DOCUMENT_AUDIT COMPLETED OVERTURNED");
    }

    @Test
    void infirmer_apres_l_emission_ne_touche_pas_le_contrat() throws Exception {
        String location = validated();
        OwnerDatabase.execute("update quote.quote set status = 'BOUND', binding = jsonb_build_object('policyId', '"
                + UUID.randomUUID() + "') where id = '" + quote.id() + "'");

        mvc.perform(audit(location, "OVERTURNED", agent()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("VALIDATED"))
                .andExpect(jsonPath("$.audit.status").value("OVERTURNED"))
                .andExpect(jsonPath("$.audit.afterIssue").value(true));
        assertThat(OwnerDatabase.queryForInt("select count(*) from quote.quote where id = '" + quote.id()
                + "' and status = 'BOUND'")).isEqualTo(1);
    }

    @Test
    void une_piece_non_echantillonnee_ne_s_audite_pas() throws Exception {
        auditRate(0);
        String location = validated();

        mvc.perform(audit(location, "CONFIRMED", agent())).andExpect(status().isConflict());
        mvc.perform(audit(location, "CONFIRMED", user("courtier", fixtures.tenant, "BROKER")))
                .andExpect(status().isForbidden());
        UUID stranger = UUID.randomUUID();
        OwnerDatabase.execute("insert into org.tenant (id, code, name) values ('%s', 'ORG-%s', 'Autre assureur')"
                .formatted(stranger, stranger.toString().substring(0, 8).toUpperCase(java.util.Locale.ROOT)));
        mvc.perform(audit(location, "CONFIRMED", user("agent", stranger, "UNDERWRITER")))
                .andExpect(status().isNotFound());
    }
}
