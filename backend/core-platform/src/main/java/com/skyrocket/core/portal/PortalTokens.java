package com.skyrocket.core.portal;

import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.JOSEObjectType;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.MACSigner;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import com.skyrocket.core.common.tenancy.TenantResolutionFilter;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Date;
import java.util.List;
import java.util.UUID;
import java.util.regex.Pattern;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.security.oauth2.core.DelegatingOAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2TokenValidator;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.BadJwtException;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtClaimValidator;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtIssuerValidator;
import org.springframework.security.oauth2.jwt.JwtTimestampValidator;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.stereotype.Component;

/**
 * Jetons d'accès du client de l'espace client (ADR-0042) : JWT HS256 signé par {@code skyrocket.portal.token-key},
 * émetteur et audience {@code skyrocket-portal}, sujet = téléphone E.164 vérifié, revendication {@code tenant_id},
 * valable 30 minutes. Ils ne valent que sur {@code /api/v1/portal/**} : l'API du back-office n'accepte que les jetons
 * Keycloak (RS256), et le portail que les siens.
 */
@Component
class PortalTokens {

    static final String ISSUER = "skyrocket-portal";
    private static final Pattern E164 = Pattern.compile("^\\+[1-9][0-9]{7,14}$");

    private final SecretKeySpec key;
    private final PortalProperties properties;
    private final Clock clock = Clock.systemUTC();

    /** Jeton émis et son échéance. */
    record IssuedToken(String value, Instant expiresAt) {}

    PortalTokens(PortalProperties properties) {
        this.key = PortalCodes.key(properties.tokenKey(), "skyrocket.portal.token-key");
        this.properties = properties;
    }

    /** 503 {@code PORTAL_UNAVAILABLE} sans clé de signature. */
    void requireAvailable() {
        if (key == null) {
            throw PortalCodes.unavailable();
        }
    }

    IssuedToken issue(UUID tenant, String phone) {
        requireAvailable();
        Instant now = clock.instant().truncatedTo(ChronoUnit.SECONDS);
        Instant expiresAt = now.plus(properties.sessionValidity());
        JWTClaimsSet claims = new JWTClaimsSet.Builder()
                .issuer(ISSUER)
                .audience(ISSUER)
                .subject(phone)
                .claim(TenantResolutionFilter.TENANT_CLAIM, tenant.toString())
                .jwtID(UUID.randomUUID().toString())
                .issueTime(Date.from(now))
                .expirationTime(Date.from(expiresAt))
                .build();
        SignedJWT jwt = new SignedJWT(new JWSHeader.Builder(JWSAlgorithm.HS256).type(JOSEObjectType.JWT).build(), claims);
        try {
            jwt.sign(new MACSigner(key));
        } catch (JOSEException e) {
            throw new IllegalStateException("Signature du jeton du portail impossible", e);
        }
        return new IssuedToken(jwt.serialize(), expiresAt);
    }

    /**
     * Décodeur des jetons du portail : signature HS256 par la clé, émetteur, audience, dates, téléphone E.164 en sujet
     * et locataire canonique ; sans clé, tout jeton est refusé (401).
     */
    JwtDecoder decoder() {
        if (key == null) {
            return token -> {
                throw new BadJwtException("Espace client non configuré : aucun jeton n'est accepté.");
            };
        }
        NimbusJwtDecoder decoder = NimbusJwtDecoder.withSecretKey(key).macAlgorithm(MacAlgorithm.HS256).build();
        List<OAuth2TokenValidator<Jwt>> validators = List.of(
                new JwtTimestampValidator(),
                new JwtIssuerValidator(ISSUER),
                new JwtClaimValidator<Object>("aud", aud -> aud instanceof List<?> list && list.contains(ISSUER)),
                new JwtClaimValidator<Object>("sub", sub -> sub instanceof String s && E164.matcher(s).matches()),
                new JwtClaimValidator<Object>(TenantResolutionFilter.TENANT_CLAIM, PortalTokens::canonicalUuid));
        decoder.setJwtValidator(new DelegatingOAuth2TokenValidator<>(validators));
        return decoder;
    }

    private static boolean canonicalUuid(Object value) {
        if (!(value instanceof String text)) {
            return false;
        }
        try {
            return UUID.fromString(text).toString().equalsIgnoreCase(text);
        } catch (IllegalArgumentException notAUuid) {
            return false;
        }
    }
}
