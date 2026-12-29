package com.skyrocket.core.portal;

import static org.hamcrest.Matchers.containsString;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.nimbusds.jose.JOSEObjectType;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.JWSSigner;
import com.nimbusds.jose.crypto.MACSigner;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import com.skyrocket.core.support.IntegrationTest;
import com.skyrocket.core.support.OwnerDatabase;
import com.skyrocket.core.support.TestUsers;
import java.time.Instant;
import java.util.Base64;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.web.servlet.MockMvc;

/**
 * Cloisonnement des jetons (§8.8, ADR-0042) : l'espace client n'accepte que ses propres jetons (HS256, émetteur et
 * audience {@code skyrocket-portal}, non expirés, avec locataire) ; l'API du back-office les refuse.
 */
class PortalSecurityTest extends IntegrationTest {

    /** Clé de signature des jetons du portail en test (IntegrationTest). */
    static final byte[] TOKEN_KEY = Base64.getDecoder().decode("BuLi4/2zvuIL4sQLDcRwNzr9HK0BNClDCDFVfYbaIP8=");
    static final String PHONE = "+224620000077";

    @Autowired
    MockMvc mvc;

    @Autowired
    PortalTokens tokens;

    UUID tenant;

    @BeforeEach
    void tenant() {
        tenant = UUID.randomUUID();
        OwnerDatabase.execute("insert into org.tenant (id, code, name) values ('%s', '%s', 'Assureur Jetons')"
                .formatted(tenant, "PORTAL-" + tenant.toString().substring(0, 8).toUpperCase(Locale.ROOT)));
    }

    static String sign(JWSSigner signer, JWSAlgorithm algorithm, JWTClaimsSet claims) throws Exception {
        SignedJWT jwt = new SignedJWT(new JWSHeader.Builder(algorithm).type(JOSEObjectType.JWT).build(), claims);
        jwt.sign(signer);
        return jwt.serialize();
    }

    JWTClaimsSet.Builder portalClaims() {
        Instant now = Instant.now();
        return new JWTClaimsSet.Builder()
                .issuer("skyrocket-portal")
                .audience("skyrocket-portal")
                .subject(PHONE)
                .claim("tenant_id", tenant.toString())
                .issueTime(Date.from(now))
                .expirationTime(Date.from(now.plusSeconds(600)));
    }

    @Test
    void un_jeton_du_portail_ouvre_l_espace_client() throws Exception {
        mvc.perform(get("/api/v1/portal/me").header("Authorization", "Bearer " + tokens.issue(tenant, PHONE).value()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.parties").isEmpty());
        mvc.perform(get("/api/v1/portal/me")
                        .header("Authorization", "Bearer " + sign(new MACSigner(TOKEN_KEY), JWSAlgorithm.HS256,
                                portalClaims().build())))
                .andExpect(status().isOk());
    }

    @Test
    void sans_jeton_l_espace_client_donne_401() throws Exception {
        mvc.perform(get("/api/v1/portal/me"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("AUTHENTICATION_REQUIRED"));
    }

    @Test
    void un_jeton_keycloak_est_refuse_sur_le_portail() throws Exception {
        String keycloak = sign(new RSASSASigner(new RSAKeyGenerator(2048).generate()), JWSAlgorithm.RS256,
                new JWTClaimsSet.Builder()
                        .issuer("http://localhost:8180/realms/skyrocket")
                        .subject("sub-agent")
                        .claim("tenant_id", tenant.toString())
                        .claim("realm_access", Map.of("roles", List.of("UNDERWRITER")))
                        .expirationTime(Date.from(Instant.now().plusSeconds(600)))
                        .build());

        mvc.perform(get("/api/v1/portal/me").header("Authorization", "Bearer " + keycloak))
                .andExpect(status().isUnauthorized());
        // Même un jeton du back-office déjà validé n'ouvre pas l'espace client : il n'en porte pas le droit.
        mvc.perform(get("/api/v1/portal/me").with(TestUsers.user("agent", tenant, "UNDERWRITER")))
                .andExpect(status().isForbidden());
    }

    @Test
    void un_jeton_du_portail_est_refuse_sur_le_back_office() throws Exception {
        String portal = tokens.issue(tenant, PHONE).value();

        for (String path : List.of("/api/v1/policies", "/api/v1/parties/" + UUID.randomUUID(), "/api/v1/me")) {
            mvc.perform(get(path).header("Authorization", "Bearer " + portal))
                    .andExpect(status().isUnauthorized());
        }
    }

    @Test
    void un_jeton_expire_ou_mal_signe_donne_401() throws Exception {
        Instant past = Instant.now().minusSeconds(3600);
        List<String> refused = List.of(
                sign(new MACSigner(new byte[32]), JWSAlgorithm.HS256, portalClaims().build()),
                sign(new MACSigner(TOKEN_KEY), JWSAlgorithm.HS256, portalClaims()
                        .issueTime(Date.from(past.minusSeconds(1800)))
                        .expirationTime(Date.from(past))
                        .build()),
                sign(new MACSigner(TOKEN_KEY), JWSAlgorithm.HS256, portalClaims().issuer("autre").build()),
                sign(new MACSigner(TOKEN_KEY), JWSAlgorithm.HS256, portalClaims().audience("autre").build()),
                sign(new MACSigner(TOKEN_KEY), JWSAlgorithm.HS256, portalClaims().claim("tenant_id", null).build()),
                sign(new MACSigner(TOKEN_KEY), JWSAlgorithm.HS256, portalClaims().subject("pas-un-numero").build()),
                "pas-un-jwt");

        for (String token : refused) {
            mvc.perform(get("/api/v1/portal/me").header("Authorization", "Bearer " + token))
                    .andExpect(status().isUnauthorized());
        }
    }

    @Test
    void les_reponses_ne_sont_pas_mises_en_cache() throws Exception {
        mvc.perform(get("/api/v1/portal/me").header("Authorization", "Bearer " + tokens.issue(tenant, PHONE).value()))
                .andExpect(header().string("Cache-Control", containsString("no-store")));
        mvc.perform(get("/api/v1/portal/me"))
                .andExpect(header().string("Cache-Control", containsString("no-store")));
    }
}
