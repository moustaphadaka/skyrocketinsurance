package com.skyrocket.gateway.support;

import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import com.skyrocket.gateway.GatewayProperties;
import com.skyrocket.gateway.security.GatewaySecurityConfig;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.NoSuchAlgorithmException;
import java.security.interfaces.RSAPublicKey;
import java.time.Instant;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;

/**
 * Jetons d'accès de test, signés par une clé RSA propre aux tests. Le décodeur de test applique les mêmes contrôles
 * que la passerelle (émetteur et audience) ; seules les clés diffèrent.
 */
public final class TestTokens {

    public static final String ISSUER = "http://localhost:8180/realms/skyrocket";
    public static final String GATEWAY_AUDIENCE = "skyrocket-agent-gateway";

    private static final KeyPair KEYS = generate();

    private TestTokens() {}

    /** Jeton signé, valable cinq minutes. */
    public static String token(String sub, String azp, List<String> audience, List<String> roles, UUID tenant) {
        JWTClaimsSet claims = new JWTClaimsSet.Builder()
                .issuer(ISSUER)
                .subject(sub)
                .audience(audience)
                .issueTime(new Date())
                .expirationTime(Date.from(Instant.now().plusSeconds(300)))
                .claim("azp", azp)
                .claim("preferred_username", sub)
                .claim("tenant_id", tenant.toString())
                .claim("realm_access", Map.of("roles", roles))
                .build();
        SignedJWT jwt = new SignedJWT(new JWSHeader(JWSAlgorithm.RS256), claims);
        try {
            jwt.sign(new RSASSASigner(KEYS.getPrivate()));
        } catch (JOSEException error) {
            throw new IllegalStateException(error);
        }
        return jwt.serialize();
    }

    /** Jeton d'agent pour la passerelle : client {@code skyrocket-mcp}, audience de la passerelle. */
    public static String agent(UUID tenant) {
        return token("agent", "skyrocket-mcp", List.of(GATEWAY_AUDIENCE, "account"), List.of("UNDERWRITER"), tenant);
    }

    private static KeyPair generate() {
        try {
            KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
            generator.initialize(2048);
            return generator.generateKeyPair();
        } catch (NoSuchAlgorithmException error) {
            throw new IllegalStateException(error);
        }
    }

    /** Décodeur de test à la place de celui qui lit les clés de Keycloak. */
    @TestConfiguration
    public static class Decoder {

        @Bean
        @Primary
        JwtDecoder testJwtDecoder(GatewayProperties gateway) {
            NimbusJwtDecoder decoder = NimbusJwtDecoder.withPublicKey((RSAPublicKey) KEYS.getPublic())
                    .build();
            decoder.setJwtValidator(GatewaySecurityConfig.validators(gateway));
            return decoder;
        }
    }
}
