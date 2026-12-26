package com.skyrocket.core.party;

import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.startsWith;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import com.skyrocket.core.support.IntegrationTest;
import com.skyrocket.core.support.OwnerDatabase;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.JwtRequestPostProcessor;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.ResultActions;

/** API des clients (§5.1 étape 1, §9.11) : recherche, doublons, création, lecture, modification, consentements. */
class PartyApiTest extends IntegrationTest {

    static final String PARTIES = "/api/v1/parties";

    static final String DIALLO = """
            {"kind": "PERSON",
             "person": {"firstName": "Mamadou", "lastName": "Diallo", "birthDate": "1985-03-12", "gender": "M"},
             "address": {"divisionCode": "GN-C-KAL", "line": "Quartier Almamya"},
             "identifiers": [{"type": "NATIONAL_ID", "country": "GN", "value": "GN-1985-0312", "validUntil": "2099-12-31"}],
             "contacts": [{"kind": "PHONE", "value": "622 12 34 56", "primary": true, "whatsapp": true}]
            """;

    @Autowired
    MockMvc mvc;

    UUID tenant;

    @BeforeEach
    void tenant() {
        tenant = PartyFixtures.tenant();
    }

    JwtRequestPostProcessor as(UUID tenantId, String username, String... roles) {
        return jwt().jwt(token -> token.subject("sub-" + username)
                .claim("preferred_username", username)
                .claim("tenant_id", tenantId.toString())
                .claim("realm_access", Map.of("roles", List.of(roles))));
    }

    JwtRequestPostProcessor agent() {
        return as(tenant, "agent", "UNDERWRITER");
    }

    JwtRequestPostProcessor courtier() {
        return as(tenant, "courtier", "BROKER");
    }

    ResultActions postTo(String path, String body, JwtRequestPostProcessor who) throws Exception {
        return mvc.perform(post(path)
                .with(who)
                .header("Idempotency-Key", UUID.randomUUID().toString())
                .contentType(MediaType.APPLICATION_JSON)
                .content(body));
    }

    static String creation(String party, String extra) {
        return party + ", \"consents\": [{\"purpose\": \"DATA_PROCESSING\", \"granted\": true, \"channel\": \"ASSISTED\"},"
                + " {\"purpose\": \"MARKETING\", \"granted\": true, \"channel\": \"ASSISTED\"}]" + extra + "}";
    }

    String createDiallo() throws Exception {
        MvcResult created = postTo(PARTIES, creation(DIALLO, ""), agent()).andExpect(status().isCreated()).andReturn();
        return JsonPath.read(created.getResponse().getContentAsString(), "$.id");
    }

    @Test
    void creer_puis_lire_un_client_rend_201_location_et_etag() throws Exception {
        MvcResult created = postTo(PARTIES, creation(DIALLO, ""), agent())
                .andExpect(status().isCreated())
                .andExpect(header().string("ETag", "\"0\""))
                .andExpect(header().string("Location", startsWith(PARTIES + "/")))
                .andExpect(jsonPath("$.displayName").value("Mamadou DIALLO"))
                .andExpect(jsonPath("$.kycLevel").value("IDENTIFIED"))
                .andReturn();
        String location = created.getResponse().getHeader("Location");

        mvc.perform(get(location).with(courtier()))
                .andExpect(status().isOk())
                .andExpect(header().string("ETag", "\"0\""))
                .andExpect(jsonPath("$.kind").value("PERSON"))
                .andExpect(jsonPath("$.person.birthDate").value("1985-03-12"))
                .andExpect(jsonPath("$.address.divisionCode").value("GN-C-KAL"))
                .andExpect(jsonPath("$.identifiers[0].value").value("GN19850312"))
                .andExpect(jsonPath("$.contacts[0].value").value("+224622123456"))
                .andExpect(jsonPath("$.contacts[0].whatsapp").value(true))
                .andExpect(jsonPath("$.consents.current", hasSize(2)))
                .andExpect(jsonPath("$.consents.current[1].purpose").value("MARKETING"))
                .andExpect(jsonPath("$.consents.history", hasSize(2)))
                .andExpect(jsonPath("$.preferredLanguage").value("fr"))
                .andExpect(jsonPath("$.createdBy").value("agent"))
                .andExpect(jsonPath("$.organization").doesNotExist())
                .andExpect(jsonPath("$._links.self.href").value(location))
                .andExpect(jsonPath("$._links.consents.href").value(location + "/consents"));
    }

    @Test
    void chercher_rend_les_clients_classes_avec_leurs_raisons() throws Exception {
        String id = createDiallo();

        postTo(PARTIES + "/search", "{\"text\": \"Mamadou Dialo\"}", courtier())
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].id").value(id))
                .andExpect(jsonPath("$.items[0].displayName").value("Mamadou DIALLO"))
                .andExpect(jsonPath("$.items[0].primaryPhone").value("+224622123456"))
                .andExpect(jsonPath("$.items[0].kycLevel").value("IDENTIFIED"))
                .andExpect(jsonPath("$.items[0].matchedOn", contains("NAME", "PHONETIC")))
                .andExpect(jsonPath("$.items[0]._links.self.href").value(PARTIES + "/" + id));
        postTo(PARTIES + "/search", "{\"text\": \"622 12 34 56\"}", courtier())
                .andExpect(jsonPath("$.items[0].matchedOn", contains("PHONE")))
                .andExpect(jsonPath("$.items[0].score").value(1.0));
        postTo(PARTIES + "/search", "{\"text\": \"M\"}", courtier())
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors[0].pointer").value("/text"));
    }

    @Test
    void verifier_les_doublons_avant_de_creer() throws Exception {
        String id = createDiallo();

        postTo(PARTIES + "/duplicate-checks", """
                {"kind": "PERSON", "person": {"firstName": "Mamadu", "lastName": "Dialo", "birthDate": "1985-03-12"},
                 "contacts": [{"kind": "PHONE", "value": "+224 655 00 00 00"}]}
                """, courtier())
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items", hasSize(1)))
                .andExpect(jsonPath("$.items[0].id").value(id))
                .andExpect(jsonPath("$.items[0].matchedOn", contains("PHONETIC", "BIRTH_DATE")));
    }

    @Test
    void creer_un_doublon_non_reconnu_rend_409() throws Exception {
        String id = createDiallo();
        String other = DIALLO.replace("GN-1985-0312", "GN-1999-0001");

        postTo(PARTIES, creation(other, ""), courtier())
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("PARTY_DUPLICATE_SUSPECTED"))
                .andExpect(jsonPath("$.detail", containsString("Mamadou DIALLO")));
        postTo(PARTIES, creation(other, ", \"acknowledgedDuplicates\": [\"" + id + "\"]"), courtier())
                .andExpect(status().isCreated());
        postTo(PARTIES, creation(DIALLO, ", \"acknowledgedDuplicates\": [\"" + id + "\"]"), courtier())
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("RESOURCE_ALREADY_EXISTS"));
    }

    @Test
    void modifier_sans_if_match_rend_428_et_perime_412() throws Exception {
        String id = createDiallo();
        String changed = DIALLO.replace("\"Diallo\"", "\"Diallo-Barry\"") + ", \"preferredLanguage\": \"en\"}";

        mvc.perform(put(PARTIES + "/" + id).with(courtier()).contentType(MediaType.APPLICATION_JSON).content(changed))
                .andExpect(status().isPreconditionRequired());
        mvc.perform(put(PARTIES + "/" + id).with(courtier()).header("If-Match", "\"0\"")
                        .contentType(MediaType.APPLICATION_JSON).content(changed))
                .andExpect(status().isOk())
                .andExpect(header().string("ETag", "\"1\""))
                .andExpect(jsonPath("$.displayName").value("Mamadou DIALLO-BARRY"))
                .andExpect(jsonPath("$.preferredLanguage").value("en"))
                .andExpect(jsonPath("$.updatedBy").value("courtier"));
        mvc.perform(put(PARTIES + "/" + id).with(courtier()).header("If-Match", "\"0\"")
                        .contentType(MediaType.APPLICATION_JSON).content(changed))
                .andExpect(status().isPreconditionFailed());
    }

    @Test
    void ajouter_un_consentement_rend_la_fiche() throws Exception {
        String id = createDiallo();

        mvc.perform(post(PARTIES + "/" + id + "/consents").with(courtier())
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .header("If-Match", "\"0\"")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"purpose\": \"MARKETING\", \"granted\": false, \"channel\": \"PAPER\"}"))
                .andExpect(status().isOk())
                .andExpect(header().string("ETag", "\"1\""))
                .andExpect(jsonPath("$.consents.current[1].granted").value(false))
                .andExpect(jsonPath("$.consents.current[1].recordedBy").value("courtier"))
                .andExpect(jsonPath("$.consents.history", hasSize(3)));
    }

    @Test
    void un_concepteur_produit_est_refuse() throws Exception {
        postTo(PARTIES + "/search", "{\"text\": \"Diallo\"}", as(tenant, "dt", "PRODUCT_DESIGNER"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("ACCESS_DENIED"));
    }

    @Test
    void un_autre_locataire_rend_404() throws Exception {
        String id = createDiallo();
        UUID other = PartyFixtures.tenant();

        mvc.perform(get(PARTIES + "/" + id).with(as(other, "agent", "UNDERWRITER")))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("RESOURCE_NOT_FOUND"));
    }

    @Test
    void la_fiche_porte_le_canal_prefere() throws Exception {
        String id = createDiallo();
        mvc.perform(get(PARTIES + "/" + id).with(agent()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.preferredChannel").value("WHATSAPP"))
                .andExpect(jsonPath("$._links.messages.href").value(PARTIES + "/" + id + "/messages"));

        // Le même client dans un autre locataire, qui préfère le SMS.
        postTo(PARTIES, creation(DIALLO, ", \"preferredChannel\": \"SMS\""),
                as(PartyFixtures.tenant(), "agent", "UNDERWRITER"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.preferredChannel").value("SMS"));
    }

    /** Message écrit en base pour le client : texte null pour un message expurgé. */
    private void message(String party, String template, String text, String createdAt) {
        OwnerDatabase.execute("""
                insert into messaging.message (tenant_id, channel, recipient, template, template_version, language,
                  text, purpose, subject_id, party_id, status, provider, provider_ref, attempts, created_at, sent_at)
                values ('%s', 'WHATSAPP', '+224622123456', '%s', 1, 'fr', '%s', 'CLIENT_NOTIFICATION', '%s', '%s',
                  'SENT', 'memory', 'memory-%s', 1, '%s', '%s')
                """.formatted(tenant, template, text, UUID.randomUUID(), party, UUID.randomUUID(), createdAt,
                createdAt));
    }

    @Test
    void l_historique_des_messages_du_client() throws Exception {
        String id = createDiallo();
        message(id, "QUOTE_ACCEPTANCE_CODE", "••••••", "2026-12-26T09:00:00Z");
        message(id, "QUOTE_ISSUED", "SkyRocket : votre devis DEV-2026-000001 R1 est prêt.", "2026-12-26T10:00:00Z");

        mvc.perform(get(PARTIES + "/" + id + "/messages").with(courtier()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items", hasSize(2)))
                .andExpect(jsonPath("$.items[0].template").value("QUOTE_ISSUED"))
                .andExpect(jsonPath("$.items[0].channel").value("WHATSAPP"))
                .andExpect(jsonPath("$.items[0].status").value("SENT"))
                .andExpect(jsonPath("$.items[0].purpose").value("CLIENT_NOTIFICATION"))
                .andExpect(jsonPath("$.items[0].recipient").value("•••••••••3456"))
                .andExpect(jsonPath("$.items[0].text").value(startsWith("SkyRocket : votre devis")))
                .andExpect(jsonPath("$.items[0].createdAt").value("2026-12-26T10:00:00Z"))
                .andExpect(jsonPath("$.items[1].template").value("QUOTE_ACCEPTANCE_CODE"))
                .andExpect(jsonPath("$.items[1].text").doesNotExist())
                .andExpect(jsonPath("$.nextCursor").doesNotExist());

        MvcResult first = mvc.perform(get(PARTIES + "/" + id + "/messages").param("limit", "1").with(agent()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items", hasSize(1)))
                .andExpect(jsonPath("$.items[0].template").value("QUOTE_ISSUED"))
                .andReturn();
        String cursor = JsonPath.read(first.getResponse().getContentAsString(), "$.nextCursor");
        mvc.perform(get(PARTIES + "/" + id + "/messages").param("limit", "1").param("cursor", cursor).with(agent()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].template").value("QUOTE_ACCEPTANCE_CODE"))
                .andExpect(jsonPath("$.nextCursor").doesNotExist());
    }

    @Test
    void les_messages_suivent_la_regle_de_lecture_de_la_fiche() throws Exception {
        String id = createDiallo();

        mvc.perform(get(PARTIES + "/" + id + "/messages").with(as(tenant, "lecteur", "CLAIMS_HANDLER")))
                .andExpect(status().isForbidden());
        mvc.perform(get(PARTIES + "/" + UUID.randomUUID() + "/messages").with(courtier()))
                .andExpect(status().isNotFound());
        mvc.perform(get(PARTIES + "/" + id + "/messages").with(as(PartyFixtures.tenant(), "autre", "BROKER")))
                .andExpect(status().isNotFound());
    }
}
