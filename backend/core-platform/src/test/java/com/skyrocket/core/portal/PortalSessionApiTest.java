package com.skyrocket.core.portal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.skyrocket.core.common.security.Actor;
import com.skyrocket.core.common.tenancy.TenantContext;
import com.skyrocket.core.messaging.internal.MemoryMessageBox;
import com.skyrocket.core.party.Party;
import com.skyrocket.core.party.PartyRequests.AddressInput;
import com.skyrocket.core.party.PartyRequests.ConsentInput;
import com.skyrocket.core.party.PartyRequests.ContactInput;
import com.skyrocket.core.party.PartyRequests.CreatePartyRequest;
import com.skyrocket.core.party.PartyRequests.PersonInput;
import com.skyrocket.core.party.PartyService;
import com.skyrocket.core.support.IntegrationTest;
import com.skyrocket.core.support.OwnerDatabase;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Session du client de l'espace client (§8.8) : code vérifié ⇒ jeton de 30 minutes ; appareil de confiance rendu une
 * fois, qui rouvre une session sans code jusqu'à sa révocation ou son expiration ; réponses jamais mises en cache.
 */
class PortalSessionApiTest extends IntegrationTest {

    static final Actor AGENT = new Actor("sub-agent", "agent", Set.of("UNDERWRITER"));
    static final Pattern CODE = Pattern.compile("code (\\d{6})");

    @Autowired
    MockMvc mvc;

    @Autowired
    ObjectMapper json;

    @Autowired
    PartyService parties;

    @Autowired
    MemoryMessageBox box;

    UUID tenantId;
    String tenant;
    String phone;
    Party party;

    @BeforeEach
    void client() {
        tenantId = UUID.randomUUID();
        tenant = "PORTAL-" + tenantId.toString().substring(0, 8).toUpperCase(Locale.ROOT);
        OwnerDatabase.execute("insert into org.tenant (id, code, name) values ('%s', '%s', 'Assurances du Fleuve')"
                .formatted(tenantId, tenant));
        phone = "+22462" + "%07d".formatted(ThreadLocalRandom.current().nextInt(10_000_000));
        party = TenantContext.callAs(tenantId, () -> parties.create(AGENT, new CreatePartyRequest("PERSON",
                new PersonInput("Fatoumata", "Camara", LocalDate.of(1988, 2, 20), "F"), null,
                new AddressInput("GN-C-KAL", "Quartier Almamya", new BigDecimal("9.509167"), new BigDecimal("-13.712222"),
                        null),
                List.of(), List.of(new ContactInput("PHONE", phone, true, false)), "fr", "SMS",
                List.of(new ConsentInput("DATA_PROCESSING", true, "ASSISTED")), List.of())));
    }

    /** Demande un code et le lit dans la boîte des messages ; rend l'identifiant du défi et le code. */
    String[] challenge() throws Exception {
        int before = box.to(phone).size();
        MvcResult result = mvc.perform(post("/api/v1/portal/{tenant}/sign-in", tenant)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"phone\":\"" + phone + "\"}"))
                .andExpect(status().isAccepted())
                .andExpect(header().string("Cache-Control", containsString("no-store")))
                .andReturn();
        String challengeId = body(result).get("challengeId").asString();
        for (int i = 0; i < 200 && box.to(phone).size() == before; i++) {
            Thread.sleep(50);
        }
        Matcher matcher = CODE.matcher(box.to(phone).getFirst().text());
        assertThat(matcher.find()).isTrue();
        return new String[] {challengeId, matcher.group(1)};
    }

    MvcResult verify(boolean trustDevice) throws Exception {
        String[] challenge = challenge();
        return mvc.perform(post("/api/v1/portal/{tenant}/sign-in/{id}/verify", tenant, challenge[0])
                        .contentType(MediaType.APPLICATION_JSON)
                        .header("User-Agent", "Mozilla/5.0 (Linux; Android 14) Mobile")
                        .content("{\"code\":\"" + challenge[1] + "\",\"trustDevice\":" + trustDevice + "}"))
                .andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", containsString("no-store")))
                .andReturn();
    }

    JsonNode body(MvcResult result) throws Exception {
        return json.readTree(result.getResponse().getContentAsString());
    }

    @Test
    void le_bon_code_ouvre_une_session_de_trente_minutes() throws Exception {
        Instant before = Instant.now();

        JsonNode session = body(verify(false));

        assertThat(session.get("tokenType").asString()).isEqualTo("Bearer");
        assertThat(Instant.parse(session.get("expiresAt").asString()))
                .isBetween(before.plus(Duration.ofMinutes(29)), before.plus(Duration.ofMinutes(31)));
        assertThat(session.has("deviceToken")).isFalse();
        mvc.perform(get("/api/v1/portal/me").header("Authorization", "Bearer " + session.get("accessToken").asString()))
                .andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", containsString("no-store")))
                .andExpect(jsonPath("$.tenant").value(tenant))
                .andExpect(jsonPath("$.phone").value(phone.substring(0, 4) + "•••••••" + phone.substring(11)))
                .andExpect(jsonPath("$.parties[0].id").value(party.id().toString()))
                .andExpect(jsonPath("$.parties[0].displayName").value(party.displayName()));
    }

    @Test
    void faire_confiance_a_l_appareil_rend_un_jeton_d_appareil_une_fois() throws Exception {
        String deviceToken = body(verify(true)).get("deviceToken").asString();

        assertThat(deviceToken).matches("[A-Za-z0-9_-]{43}");
        assertThat(OwnerDatabase.queryForInt(("select count(*) from portal.trusted_device where phone = '%s'"
                + " and token_hash ~ '^[0-9a-f]{64}$' and position('%s' in token_hash) = 0"
                + " and user_agent like 'Mozilla/5.0%%' and expires_at > now() + interval '89 days'")
                .formatted(phone, deviceToken))).isEqualTo(1);
        mvc.perform(post("/api/v1/portal/{tenant}/sessions/device", tenant)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"deviceToken\":\"" + deviceToken + "\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.deviceToken").doesNotExist());
    }

    @Test
    void l_appareil_de_confiance_rouvre_une_session_sans_code() throws Exception {
        String deviceToken = body(verify(true)).get("deviceToken").asString();
        int sent = box.to(phone).size();

        MvcResult reopened = mvc.perform(post("/api/v1/portal/{tenant}/sessions/device", tenant)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"deviceToken\":\"" + deviceToken + "\"}"))
                .andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", containsString("no-store")))
                .andReturn();

        assertThat(box.to(phone)).hasSize(sent);
        mvc.perform(get("/api/v1/portal/me")
                        .header("Authorization", "Bearer " + body(reopened).get("accessToken").asString()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.parties[0].id").value(party.id().toString()));
    }

    @Test
    void un_appareil_revoque_ou_expire_donne_401() throws Exception {
        String revoked = body(verify(true)).get("deviceToken").asString();
        OwnerDatabase.execute("update portal.trusted_device set revoked_at = now() where phone = '%s'".formatted(phone));
        OwnerDatabase.execute("update portal.sign_in_challenge set created_at = created_at - interval '2 minutes'"
                + " where phone = '%s'".formatted(phone));
        String expired = body(verify(true)).get("deviceToken").asString();
        OwnerDatabase.execute(("update portal.trusted_device set expires_at = now() - interval '1 second'"
                + " where phone = '%s' and revoked_at is null").formatted(phone));

        for (String token : List.of(revoked, expired, "inconnu-" + "x".repeat(35))) {
            mvc.perform(post("/api/v1/portal/{tenant}/sessions/device", tenant)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"deviceToken\":\"" + token + "\"}"))
                    .andExpect(status().isUnauthorized())
                    .andExpect(jsonPath("$.code").value("DEVICE_NOT_TRUSTED"));
        }
    }

    @Test
    void un_appareil_d_un_autre_locataire_donne_401() throws Exception {
        String deviceToken = body(verify(true)).get("deviceToken").asString();
        String other = PortalBrandApiTest.tenant("Autre Assureur");

        mvc.perform(post("/api/v1/portal/{tenant}/sessions/device", other)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"deviceToken\":\"" + deviceToken + "\"}"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("DEVICE_NOT_TRUSTED"));
    }

    @Test
    void se_deconnecter_revoque_l_appareil() throws Exception {
        JsonNode session = body(verify(true));
        String deviceToken = session.get("deviceToken").asString();

        mvc.perform(post("/api/v1/portal/sign-out")
                        .header("Authorization", "Bearer " + session.get("accessToken").asString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"deviceToken\":\"" + deviceToken + "\"}"))
                .andExpect(status().isNoContent());

        assertThat(OwnerDatabase.queryForInt("select count(*) from portal.trusted_device where phone = '%s'"
                .formatted(phone) + " and revoked_at is not null")).isEqualTo(1);
        mvc.perform(post("/api/v1/portal/{tenant}/sessions/device", tenant)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"deviceToken\":\"" + deviceToken + "\"}"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void un_code_faux_donne_400_sans_session() throws Exception {
        String[] challenge = challenge();
        String wrong = challenge[1].equals("000000") ? "111111" : "000000";

        mvc.perform(post("/api/v1/portal/{tenant}/sign-in/{id}/verify", tenant, challenge[0])
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"code\":\"" + wrong + "\",\"trustDevice\":true}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_SIGN_IN_CODE"))
                .andExpect(jsonPath("$.accessToken").doesNotExist());
        assertThat(OwnerDatabase.queryForInt(
                "select count(*) from portal.trusted_device where phone = '%s'".formatted(phone))).isZero();
    }

    @Test
    void un_locataire_inconnu_donne_404() throws Exception {
        mvc.perform(post("/api/v1/portal/{tenant}/sign-in", "INCONNU-0000")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"phone\":\"" + phone + "\"}"))
                .andExpect(status().isNotFound());
    }
}
