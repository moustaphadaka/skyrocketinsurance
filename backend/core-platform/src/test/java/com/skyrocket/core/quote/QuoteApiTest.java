package com.skyrocket.core.quote;

import static com.skyrocket.core.support.TestUsers.user;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.matchesPattern;
import static org.hamcrest.Matchers.notNullValue;
import static org.hamcrest.Matchers.startsWith;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.skyrocket.core.support.IntegrationTest;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.JwtRequestPostProcessor;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.ResultActions;

/** API des devis (contrat {@code quote.yaml}) : création, lecture, actions sous If-Match, liste, droits. */
class QuoteApiTest extends IntegrationTest {

    static final String QUOTES = "/api/v1/quotes";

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

    JwtRequestPostProcessor broker() {
        return user("courtier", tenant, "BROKER");
    }

    String body(UUID party, String plan) {
        return """
                {"partyId": "%s", "productCode": "AUTO-PART-GN", "versionNumber": "0.1", "plan": "%s", "options": [],
                 "inputs": {"puissanceFiscale": 7, "energie": "ESSENCE", "zone": "CONAKRY", "valeurVenale": 5000000,
                            "antivol": false},
                 "effectiveDate": "%s"}
                """.formatted(party, plan, effect);
    }

    static MockHttpServletRequestBuilder postJson(String path, String json) {
        return post(path).contentType(MediaType.APPLICATION_JSON)
                .header("Idempotency-Key", UUID.randomUUID().toString())
                .content(json);
    }

    static MockHttpServletRequestBuilder action(String path, String etag) {
        MockHttpServletRequestBuilder request = post(path).header("Idempotency-Key", UUID.randomUUID().toString());
        return etag == null ? request : request.header("If-Match", etag);
    }

    /** Crée un devis Tiers pour le client et renvoie son adresse. */
    String create(UUID party, JwtRequestPostProcessor who) throws Exception {
        return mvc.perform(postJson(QUOTES, body(party, "TIERS")).with(who))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getHeader("Location");
    }

    ResultActions perform(MockHttpServletRequestBuilder request) throws Exception {
        return mvc.perform(request.with(agent()));
    }

    /** Locataire dont la version 0.1 se déclare par son questionnaire. */
    UUID tenantWithQuestionnaire() {
        UUID other = com.skyrocket.core.product.studio.PublishedProducts.newTenant();
        com.skyrocket.core.product.studio.PublishedProducts.auto(other, "PUBLISHED",
                com.skyrocket.core.product.studio.Fixtures.withQuestionnaire(
                        com.skyrocket.core.product.studio.Fixtures.autoParticulierWithPricing()));
        return other;
    }

    String answersBody(UUID party, String answers) {
        return """
                {"partyId": "%s", "productCode": "AUTO-PART-GN", "versionNumber": "0.1", "plan": "TIERS", "options": [],
                 "answers": %s, "effectiveDate": "%s"}
                """.formatted(party, answers, effect);
    }

    @Test
    void un_devis_se_declare_par_son_questionnaire() throws Exception {
        UUID other = tenantWithQuestionnaire();
        UUID client = QuoteFixtures.party(other, "Aïssatou", "Barry");
        JwtRequestPostProcessor agent = user("agent", other, "UNDERWRITER");
        String answers = """
                {"usage": "PRIVE", "puissanceFiscale": 7, "energie": "ESSENCE", "valeurVenale": 5000000,
                 "antivol": true, "antivolMarque": "Kryptos K2", "zone": "CONAKRY", "transportRemunere": false,
                 "dateAchat": "2024-03-01"}""";

        String location = mvc.perform(postJson(QUOTES, answersBody(client, answers)).with(agent))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.answers.antivolMarque").value("Kryptos K2"))
                .andExpect(jsonPath("$.answers.dateAchat").doesNotExist())
                .andExpect(jsonPath("$.inputs.puissanceFiscale").value(7))
                .andExpect(jsonPath("$.inputs.usage").doesNotExist())
                .andExpect(jsonPath("$.declaration").doesNotExist())
                .andReturn().getResponse().getHeader("Location");
        mvc.perform(action(location + "/pricing", "\"0\"").with(agent))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("PRICED"));
        mvc.perform(action(location + "/issue", "\"1\"").with(agent))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("ISSUED"))
                .andExpect(jsonPath("$.declaration.declaredAt", notNullValue()))
                .andExpect(jsonPath("$.declaration.answers", hasSize(8)))
                .andExpect(jsonPath("$.declaration.answers[0].code").value("usage"))
                .andExpect(jsonPath("$.declaration.answers[0].purpose").value("NEED"))
                .andExpect(jsonPath("$.declaration.answers[0].label").value("Usage du véhicule"))
                .andExpect(jsonPath("$.declaration.answers[0].answer").value("PRIVE"))
                .andExpect(jsonPath("$.declaration.answers[0].answerLabel").value("Usage privé"))
                .andExpect(jsonPath("$.declaration.answers[0].contractual").value(false))
                .andExpect(jsonPath("$.declaration.answers[4].answer").value(true))
                .andExpect(jsonPath("$.declaration.answers[4].answerLabel").doesNotExist());

        mvc.perform(get(location).header("Accept-Language", "en").with(agent))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.declaration.answers[0].label").value("Vehicle use"))
                .andExpect(jsonPath("$.declaration.answers[0].answerLabel").value("Private use"))
                .andExpect(jsonPath("$.declaration.answers[7].label").value("Does the vehicle carry passengers for payment?"));
    }

    @Test
    void une_reponse_invalide_rend_400_sous_answers() throws Exception {
        UUID other = tenantWithQuestionnaire();
        UUID client = QuoteFixtures.party(other, "Aïssatou", "Barry");
        JwtRequestPostProcessor agent = user("agent", other, "UNDERWRITER");

        mvc.perform(postJson(QUOTES, answersBody(client, "{\"puissanceFiscale\": 60, \"couleur\": \"rouge\"}"))
                        .with(agent))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.errors[0].pointer").value("/answers/puissanceFiscale"))
                .andExpect(jsonPath("$.errors[0].code").value("OUT_OF_RANGE"))
                .andExpect(jsonPath("$.errors[1].pointer").value("/answers/couleur"))
                .andExpect(jsonPath("$.errors[1].code").value("UNKNOWN_FIELD"));
        String location = mvc.perform(postJson(QUOTES, answersBody(client, "{\"puissanceFiscale\": 7}")).with(agent))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getHeader("Location");
        mvc.perform(action(location + "/pricing", "\"0\"").with(agent))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors[0].pointer").value("/answers/usage"))
                .andExpect(jsonPath("$.errors[0].code").value("REQUIRED"));
    }

    @Test
    void creer_puis_lire_un_devis_rend_201_location_et_etag() throws Exception {
        String location = mvc.perform(postJson(QUOTES, body(diallo, "TIERS")).with(agent()))
                .andExpect(status().isCreated())
                .andExpect(header().string("Location", startsWith(QUOTES + "/")))
                .andExpect(header().string("ETag", "\"0\""))
                .andExpect(jsonPath("$.number", matchesPattern("DEV-\\d{4}-000001")))
                .andExpect(jsonPath("$.revision").value(1))
                .andExpect(jsonPath("$.reference", matchesPattern("DEV-\\d{4}-000001 R1")))
                .andExpect(jsonPath("$.status").value("DRAFT"))
                .andExpect(jsonPath("$.party.id").value(diallo.toString()))
                .andExpect(jsonPath("$.party.displayName").value("Mamadou DIALLO"))
                .andExpect(jsonPath("$.product.code").value("AUTO-PART-GN"))
                .andExpect(jsonPath("$.product.name").value("Auto Particulier Guinée"))
                .andExpect(jsonPath("$.product.version").value("0.1"))
                .andExpect(jsonPath("$.plan").value("TIERS"))
                .andExpect(jsonPath("$.inputs.zone").value("CONAKRY"))
                .andExpect(jsonPath("$.inputs.puissanceFiscale").value(7))
                .andExpect(jsonPath("$.effectiveDate").value(effect.toString()))
                .andExpect(jsonPath("$.createdBy").value("agent"))
                .andReturn().getResponse().getHeader("Location");

        perform(get(location))
                .andExpect(status().isOk())
                .andExpect(header().string("ETag", "\"0\""))
                .andExpect(jsonPath("$._links.self.href").value(location))
                .andExpect(jsonPath("$._links.party.href").value("/api/v1/parties/" + diallo))
                .andExpect(jsonPath("$._links.history.href").value(location + "/history"));

        perform(postJson(QUOTES, body(UUID.randomUUID(), "PREMIUM")))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors[0].pointer").value("/partyId"))
                .andExpect(jsonPath("$.errors[1].pointer").value("/plan"));
    }

    /** Locataire à règles ; délégations : agent (remise 10 %, niveau 1), souscripteur (25 %, tous niveaux). */
    void tenantWithRules() {
        tenant = QuoteFixtures.tenantWithRules();
        diallo = QuoteFixtures.party(tenant, "Mamadou", "Diallo");
        QuoteFixtures.delegate(tenant, "agent", 10, 1);
        QuoteFixtures.delegate(tenant, "souscripteur", 25, 3);
    }

    JwtRequestPostProcessor underwriter() {
        return user("souscripteur", tenant, "UNDERWRITER");
    }

    /** Devis Tiers renvoyé au niveau 2 (valeur vénale 200 000 000 GNF), tarifé par l'agent ; ETag "1". */
    String referred() throws Exception {
        String body = """
                {"partyId": "%s", "productCode": "AUTO-PART-GN", "versionNumber": "0.1", "plan": "TIERS", "options": [],
                 "inputs": {"puissanceFiscale": 7, "energie": "ESSENCE", "zone": "CONAKRY", "valeurVenale": 200000000,
                            "antivol": false, "remise": 0, "dureeMois": 12, "fractionnement": "ANNUEL"},
                 "effectiveDate": "%s"}
                """.formatted(diallo, effect);
        String quote = mvc.perform(postJson(QUOTES, body).with(agent()))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getHeader("Location");
        perform(action(quote + "/pricing", "\"0\""))
                .andExpect(status().isOk())
                .andExpect(header().string("ETag", "\"1\""))
                .andExpect(jsonPath("$.status").value("REFERRED"))
                .andExpect(jsonPath("$.referral.level").value(2))
                .andExpect(jsonPath("$.referral.decidedBy").doesNotExist())
                .andExpect(jsonPath("$.rules[0].code").value("VALEUR_ELEVEE"))
                .andExpect(jsonPath("$.rules[0].effect").value("REFERRAL"))
                .andExpect(jsonPath("$.rules[0].message").value("Valeur vénale supérieure à 150 000 000 GNF."))
                .andExpect(jsonPath("$.rules[0].level").value(2))
                .andExpect(jsonPath("$.rules[1].code").value("SANS_ANTIVOL"))
                .andExpect(jsonPath("$.rules[1].level").doesNotExist())
                .andExpect(jsonPath("$._links.approveReferral").doesNotExist())
                .andExpect(jsonPath("$._links.issue").doesNotExist());
        return quote;
    }

    @Test
    void un_renvoi_s_accorde_sous_if_match() throws Exception {
        tenantWithRules();
        String quote = referred();

        mvc.perform(get(quote).header("Accept-Language", "en").with(underwriter()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.rules[0].message").value("Market value above GNF 150,000,000."))
                .andExpect(jsonPath("$._links.approveReferral.href").value(quote + "/referral-approval"))
                .andExpect(jsonPath("$._links.rejectReferral.href").value(quote + "/referral-rejection"));
        mvc.perform(action(quote + "/referral-approval", null).with(underwriter()))
                .andExpect(status().isPreconditionRequired());

        mvc.perform(action(quote + "/referral-approval", "\"1\"").with(underwriter()))
                .andExpect(status().isOk())
                .andExpect(header().string("ETag", "\"2\""))
                .andExpect(jsonPath("$.status").value("PRICED"))
                .andExpect(jsonPath("$.referral.level").value(2))
                .andExpect(jsonPath("$.referral.decidedBy").value("souscripteur"))
                .andExpect(jsonPath("$.referral.decidedAt").value(notNullValue()))
                .andExpect(jsonPath("$.referral.comment").doesNotExist())
                .andExpect(jsonPath("$._links.issue.href").value(quote + "/issue"));

        String other = referred();
        mvc.perform(action(other + "/referral-rejection", "\"1\"").with(underwriter())
                        .contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors[0].pointer").value("/comment"));
        mvc.perform(action(other + "/referral-rejection", "\"1\"").with(underwriter())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"comment\": \"Risque trop élevé.\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("DECLINED"))
                .andExpect(jsonPath("$.referral.comment").value("Risque trop élevé."))
                .andExpect(jsonPath("$._links.update").doesNotExist());
        mvc.perform(action(other + "/referral-approval", "\"2\"").with(underwriter()))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("INVALID_STATE_TRANSITION"));
    }

    @Test
    void un_renvoi_au_dela_de_la_delegation_rend_403() throws Exception {
        tenantWithRules();
        String quote = referred();

        perform(action(quote + "/referral-approval", "\"1\"").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"comment\": \"Je valide.\"}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("DELEGATION_EXCEEDED"));
        mvc.perform(action(quote + "/referral-rejection", "\"1\"").with(broker())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"comment\": \"Non.\"}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("ACCESS_DENIED"));
    }

    @Test
    void les_liens_d_action_suivent_l_etat() throws Exception {
        String quote = create(diallo, agent());
        perform(get(quote))
                .andExpect(jsonPath("$._links.update.href").value(quote))
                .andExpect(jsonPath("$._links.price.href").value(quote + "/pricing"))
                .andExpect(jsonPath("$._links.compare.href").value(quote + "/plan-comparisons"))
                .andExpect(jsonPath("$._links.cancel.href").value(quote + "/cancellation"))
                .andExpect(jsonPath("$._links.issue").doesNotExist())
                .andExpect(jsonPath("$._links.revise").doesNotExist());

        perform(action(quote + "/pricing", "\"0\"")).andExpect(status().isOk())
                .andExpect(jsonPath("$._links.issue.href").value(quote + "/issue"));
        perform(action(quote + "/issue", "\"1\"")).andExpect(status().isOk())
                .andExpect(jsonPath("$._links.revise.href").value(quote + "/revisions"))
                .andExpect(jsonPath("$._links.cancel.href").value(quote + "/cancellation"))
                .andExpect(jsonPath("$._links.update").doesNotExist())
                .andExpect(jsonPath("$._links.price").doesNotExist())
                .andExpect(jsonPath("$._links.issue").doesNotExist());
        perform(action(quote + "/cancellation", "\"2\"")).andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("CANCELLED"))
                .andExpect(jsonPath("$._links.cancel").doesNotExist())
                .andExpect(jsonPath("$._links.revise").doesNotExist());
    }

    @Test
    void tarifer_puis_emettre_sous_if_match() throws Exception {
        String quote = create(diallo, agent());

        perform(action(quote + "/pricing", null)).andExpect(status().isPreconditionRequired());
        perform(action(quote + "/pricing", "\"0\""))
                .andExpect(status().isOk())
                .andExpect(header().string("ETag", "\"1\""))
                .andExpect(jsonPath("$.status").value("PRICED"))
                .andExpect(jsonPath("$.price.currency").value("GNF"))
                .andExpect(jsonPath("$.price.plan").value("TIERS"))
                .andExpect(jsonPath("$.price.coverages[0].coverage").value("RC"))
                .andExpect(jsonPath("$.price.coverages[0].premium.amount").value("120000"))
                .andExpect(jsonPath("$.price.total.amount").value("135000"))
                .andExpect(jsonPath("$.price.pack.version").value("2000.1"))
                .andExpect(jsonPath("$.price.invoice.total.amount").value("157000"))
                .andExpect(jsonPath("$.price.invoice.taxes[0].label.fr", notNullValue()))
                .andExpect(jsonPath("$.price.schedule[0].dueDate").value(effect.toString()))
                .andExpect(jsonPath("$.total.amount").value("157000"));
        perform(action(quote + "/pricing", "\"0\"")).andExpect(status().isPreconditionFailed());

        perform(action(quote + "/plan-comparisons", null))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items", hasSize(3)))
                .andExpect(jsonPath("$.items[0].plan").value("TIERS"))
                .andExpect(jsonPath("$.items[0].name").value("Tiers"))
                .andExpect(jsonPath("$.items[0].price.invoice.total.amount").value("157000"))
                .andExpect(jsonPath("$.items[2].plan").value("TOUS_RISQUES"));

        perform(action(quote + "/issue", "\"1\""))
                .andExpect(status().isOk())
                .andExpect(header().string("ETag", "\"2\""))
                .andExpect(jsonPath("$.status").value("ISSUED"))
                .andExpect(jsonPath("$.validUntil").value(LocalDate.now(ZoneOffset.UTC).plusDays(30).toString()))
                .andExpect(jsonPath("$.issuedBy").value("agent"))
                .andExpect(jsonPath("$.issuedAt", notNullValue()));
    }

    @Test
    void modifier_un_devis_emis_rend_409() throws Exception {
        String quote = create(diallo, agent());
        perform(action(quote + "/pricing", "\"0\"")).andExpect(status().isOk());
        perform(action(quote + "/issue", "\"1\"")).andExpect(status().isOk());

        perform(put(quote).contentType(MediaType.APPLICATION_JSON).header("If-Match", "\"2\"")
                        .content(body(diallo, "TIERS_PLUS")))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("INVALID_STATE_TRANSITION"));
        perform(put(quote).contentType(MediaType.APPLICATION_JSON).content(body(diallo, "TIERS_PLUS")))
                .andExpect(status().isPreconditionRequired());
    }

    @Test
    void reviser_rend_201_et_la_nouvelle_revision() throws Exception {
        String first = create(diallo, agent());
        perform(action(first + "/pricing", "\"0\"")).andExpect(status().isOk());
        perform(action(first + "/issue", "\"1\"")).andExpect(status().isOk());

        String second = mvc.perform(action(first + "/revisions", "\"2\"").with(broker()))
                .andExpect(status().isCreated())
                .andExpect(header().string("ETag", "\"0\""))
                .andExpect(jsonPath("$.revision").value(2))
                .andExpect(jsonPath("$.status").value("DRAFT"))
                .andExpect(jsonPath("$.createdBy").value("courtier"))
                .andReturn().getResponse().getHeader("Location");

        perform(get(first))
                .andExpect(jsonPath("$.status").value("SUPERSEDED"))
                .andExpect(jsonPath("$._links.supersededBy.href").value(second));
        perform(get(second + "/revisions"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items", hasSize(2)))
                .andExpect(jsonPath("$.items[0].revision").value(2))
                .andExpect(jsonPath("$.items[1].revision").value(1))
                .andExpect(jsonPath("$.items[1].status").value("SUPERSEDED"));
        perform(get(first + "/history"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[*].action").value(org.hamcrest.Matchers.contains(
                        "QUOTE_CREATED", "QUOTE_PRICED", "QUOTE_ISSUED", "QUOTE_REVISED")))
                .andExpect(jsonPath("$.items[3].actorName").value("courtier"));
    }

    @Test
    void lister_les_devis_d_un_client() throws Exception {
        UUID camara = QuoteFixtures.party(tenant, "Fatoumata", "Camara");
        String first = create(diallo, agent());
        create(diallo, agent());
        create(camara, broker());
        perform(action(first + "/pricing", "\"0\"")).andExpect(status().isOk());

        perform(get(QUOTES).param("party", diallo.toString()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items", hasSize(2)))
                .andExpect(jsonPath("$.items[0].party.displayName").value("Mamadou DIALLO"))
                .andExpect(jsonPath("$.items[0].product.name").value("Auto Particulier Guinée"))
                .andExpect(jsonPath("$.items[1].status").value("PRICED"))
                .andExpect(jsonPath("$.items[1].total.amount").value("157000"))
                .andExpect(jsonPath("$.items[1]._links.self.href").value(first));
        mvc.perform(get(QUOTES).param("mine", "true").with(broker()))
                .andExpect(jsonPath("$.items", hasSize(1)))
                .andExpect(jsonPath("$.items[0].party.displayName").value("Fatoumata CAMARA"));
        perform(get(QUOTES).param("status", "PRICED"))
                .andExpect(jsonPath("$.items", hasSize(1)));
        perform(get(QUOTES).param("status", "SIGNED"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors[0].pointer").value("/status"));
        perform(get(QUOTES).param("limit", "2"))
                .andExpect(jsonPath("$.items", hasSize(2)))
                .andExpect(jsonPath("$.nextCursor", notNullValue()))
                .andExpect(jsonPath("$._links.next.href", notNullValue()));
    }

    @Test
    void un_concepteur_produit_est_refuse() throws Exception {
        mvc.perform(get(QUOTES).with(user("dt", tenant, "PRODUCT_DESIGNER")))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("ACCESS_DENIED"));
    }

    @Test
    void un_autre_locataire_rend_404() throws Exception {
        String quote = create(diallo, agent());
        UUID other = QuoteFixtures.tenant();

        mvc.perform(get(quote).with(user("agent", other, "UNDERWRITER")))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("RESOURCE_NOT_FOUND"));
    }
}
