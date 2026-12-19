package com.skyrocket.core.common.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;

import com.skyrocket.kernel.error.BusinessException;
import com.skyrocket.kernel.error.ErrorCode;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;

class ActorTest {

    @AfterEach
    void clear() {
        SecurityContextHolder.clearContext();
    }

    static void authenticate(Map<String, Object> claims) {
        var jwt = Jwt.withTokenValue("jeton")
                .header("alg", "RS256")
                .subject("3f1c0a52-7d0e-4a8e-9a55-1b2c3d4e5f60")
                .issuedAt(Instant.now())
                .claims(c -> c.putAll(claims))
                .build();
        SecurityContextHolder.getContext().setAuthentication(new JwtAuthenticationToken(jwt));
    }

    @Test
    void l_acteur_courant_vient_du_jeton_avec_ses_seuls_roles_metier() {
        authenticate(Map.of(
                "preferred_username",
                "dt",
                "realm_access",
                Map.of("roles", List.of("PRODUCT_DESIGNER", "offline_access", "default-roles-skyrocket", "LEGAL_REVIEWER"))));

        Actor actor = Actor.current();

        assertThat(actor.subject()).isEqualTo("3f1c0a52-7d0e-4a8e-9a55-1b2c3d4e5f60");
        assertThat(actor.username()).isEqualTo("dt");
        assertThat(actor.roles()).containsExactlyInAnyOrder("PRODUCT_DESIGNER", "LEGAL_REVIEWER");
        assertThat(actor.has("PRODUCT_DESIGNER")).isTrue();
        assertThat(actor.has("offline_access")).isFalse();
    }

    @Test
    void sans_roles_ni_nom_l_acteur_reste_utilisable() {
        authenticate(Map.of("realm_access", Map.of("roles", "PRODUCT_DESIGNER")));

        Actor actor = Actor.current();

        assertThat(actor.roles()).isEmpty();
        assertThat(actor.username()).isEqualTo(actor.subject());
    }

    @Test
    void exiger_un_role_refuse_l_acteur_qui_n_en_a_aucun() {
        var designer = new Actor("sub", "dt", java.util.Set.of("PRODUCT_DESIGNER"));

        assertThat(designer.requireAnyRole("LEGAL_REVIEWER", "PRODUCT_DESIGNER")).isSameAs(designer);
        var error = catchThrowableOfType(BusinessException.class, () -> designer.requireAnyRole("TENANT_ADMIN"));
        assertThat(error.code()).isEqualTo(ErrorCode.ACCESS_DENIED);
        assertThat(error.detail().in("en")).contains("TENANT_ADMIN");
    }

    @Test
    void sans_jeton_il_n_y_a_pas_d_acteur() {
        var error = catchThrowableOfType(BusinessException.class, Actor::current);

        assertThat(error.code()).isEqualTo(ErrorCode.AUTHENTICATION_REQUIRED);
    }
}
