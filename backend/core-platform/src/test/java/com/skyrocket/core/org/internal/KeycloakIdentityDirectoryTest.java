package com.skyrocket.core.org.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.content;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.jsonPath;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withCreatedEntity;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withException;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import com.skyrocket.core.org.DirectoryUser;
import com.skyrocket.core.org.NewDirectoryUser;
import com.skyrocket.kernel.error.BusinessException;
import com.skyrocket.kernel.error.ErrorCode;
import java.io.IOException;
import java.net.URI;
import java.util.Set;
import java.util.UUID;
import org.hamcrest.Matchers;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.ExpectedCount;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

/** Adaptateur Keycloak de l'annuaire des identités : requêtes envoyées à l'API d'administration. */
class KeycloakIdentityDirectoryTest {

    static final String ISSUER = "http://keycloak:8180/realms/skyrocket";
    static final String ADMIN = "http://keycloak:8180/admin/realms/skyrocket";
    static final UUID TENANT = UUID.fromString("0193f6d0-0000-7000-8000-000000000001");
    static final UUID OTHER = UUID.fromString("0193f6d0-0000-7000-8000-000000000002");

    MockRestServiceServer server;
    KeycloakIdentityDirectory directory;

    @BeforeEach
    void setUp() {
        RestClient.Builder builder = RestClient.builder();
        server = MockRestServiceServer.bindTo(builder).build();
        directory = new KeycloakIdentityDirectory(
                builder, new IdentityProperties("skyrocket-admin-api", "secret"), ISSUER);
    }

    void expectToken() {
        server.expect(ExpectedCount.once(), requestTo(ISSUER + "/protocol/openid-connect/token"))
                .andExpect(method(HttpMethod.POST))
                .andExpect(content().string(Matchers.containsString("grant_type=client_credentials")))
                .andExpect(content().string(Matchers.containsString("client_id=skyrocket-admin-api")))
                .andRespond(withSuccess("{\"access_token\": \"jeton\", \"expires_in\": 300}", MediaType.APPLICATION_JSON));
    }

    static String user(String id, String username, UUID tenant, boolean enabled) {
        return """
                {"id": "%s", "username": "%s", "firstName": "Prénom %s", "lastName": "Nom", "email": "%s@exemple.gn",
                 "enabled": %s, "attributes": {"tenant_id": ["%s"]}}
                """.formatted(id, username, username, username, enabled, tenant);
    }

    @Test
    void liste_les_utilisateurs_du_locataire_avec_leurs_roles_metier() {
        expectToken();
        server.expect(requestTo(ADMIN + "/users?q=tenant_id:" + TENANT + "&briefRepresentation=false&first=0&max=1000"))
                .andExpect(method(HttpMethod.GET))
                .andRespond(withSuccess(
                        "[" + user("id-2", "dt", TENANT, true) + "," + user("id-1", "agent", TENANT, false) + ","
                                + user("id-9", "intrus", OTHER, true) + "]",
                        MediaType.APPLICATION_JSON));
        server.expect(requestTo(ADMIN + "/users/id-2/role-mappings/realm"))
                .andRespond(withSuccess(
                        "[{\"name\": \"PRODUCT_DESIGNER\"}, {\"name\": \"default-roles-skyrocket\"}]",
                        MediaType.APPLICATION_JSON));
        server.expect(requestTo(ADMIN + "/users/id-1/role-mappings/realm"))
                .andRespond(withSuccess("[{\"name\": \"UNDERWRITER\"}, {\"name\": \"offline_access\"}]",
                        MediaType.APPLICATION_JSON));

        var users = directory.users(TENANT);

        assertThat(users).extracting(DirectoryUser::username).containsExactly("agent", "dt");
        assertThat(users.getFirst().roles()).containsExactly("UNDERWRITER");
        assertThat(users.getFirst().enabled()).isFalse();
        assertThat(users.getLast().roles()).containsExactly("PRODUCT_DESIGNER");
        assertThat(users.getLast().firstName()).isEqualTo("Prénom dt");
        assertThat(users.getLast().email()).isEqualTo("dt@exemple.gn");
        server.verify();
    }

    @Test
    void un_utilisateur_d_un_autre_locataire_est_introuvable() {
        expectToken();
        server.expect(requestTo(ADMIN + "/users?username=intrus&exact=true&briefRepresentation=false"))
                .andRespond(withSuccess("[" + user("id-9", "intrus", OTHER, true) + "]", MediaType.APPLICATION_JSON));
        server.expect(requestTo(ADMIN + "/users?username=agent&exact=true&briefRepresentation=false"))
                .andRespond(withSuccess("[" + user("id-1", "agent", TENANT, true) + "]", MediaType.APPLICATION_JSON));
        server.expect(requestTo(ADMIN + "/users/id-1/role-mappings/realm"))
                .andRespond(withSuccess("[{\"name\": \"UNDERWRITER\"}]", MediaType.APPLICATION_JSON));

        assertThat(directory.user(TENANT, "intrus")).isEmpty();
        assertThat(directory.user(TENANT, "agent")).map(DirectoryUser::roles).contains(Set.of("UNDERWRITER"));
        server.verify();
    }

    @Test
    void creer_un_utilisateur_pose_le_locataire_le_mot_de_passe_temporaire_et_les_roles() {
        expectToken();
        server.expect(requestTo(ADMIN + "/users"))
                .andExpect(method(HttpMethod.POST))
                .andExpect(jsonPath("$.username").value("agent.matoto"))
                .andExpect(jsonPath("$.enabled").value(true))
                .andExpect(jsonPath("$.attributes.tenant_id[0]").value(TENANT.toString()))
                .andExpect(jsonPath("$.requiredActions[0]").value("UPDATE_PASSWORD"))
                .andExpect(jsonPath("$.credentials[0].type").value("password"))
                .andExpect(jsonPath("$.credentials[0].temporary").value(true))
                .andExpect(jsonPath("$.credentials[0].value").value(Matchers.matchesPattern("^[A-Za-z0-9]{16}$")))
                .andRespond(withCreatedEntity(URI.create(ADMIN + "/users/id-new")));
        server.expect(requestTo(ADMIN + "/roles/UNDERWRITER"))
                .andRespond(withSuccess("{\"id\": \"r-uw\", \"name\": \"UNDERWRITER\"}", MediaType.APPLICATION_JSON));
        server.expect(requestTo(ADMIN + "/users/id-new/role-mappings/realm"))
                .andExpect(method(HttpMethod.POST))
                .andExpect(jsonPath("$[0].id").value("r-uw"))
                .andExpect(jsonPath("$[0].name").value("UNDERWRITER"))
                .andRespond(withStatus(HttpStatus.NO_CONTENT));

        String password = directory.create(TENANT, new NewDirectoryUser(
                "agent.matoto", "Mariama", "Camara", "mariama@exemple.gn", Set.of("UNDERWRITER")));

        assertThat(password).matches("^[A-Za-z0-9]{16}$");
        server.verify();
    }

    @Test
    void mettre_a_jour_n_envoie_que_la_difference_des_roles() {
        expectToken();
        server.expect(requestTo(ADMIN + "/users?username=agent&exact=true&briefRepresentation=false"))
                .andRespond(withSuccess("[" + user("id-1", "agent", TENANT, true) + "]", MediaType.APPLICATION_JSON));
        server.expect(requestTo(ADMIN + "/users/id-1"))
                .andExpect(method(HttpMethod.PUT))
                .andExpect(jsonPath("$.enabled").value(false))
                .andExpect(jsonPath("$.attributes.tenant_id[0]").value(TENANT.toString()))
                .andExpect(jsonPath("$.firstName").value("Prénom agent"))
                .andRespond(withStatus(HttpStatus.NO_CONTENT));
        server.expect(requestTo(ADMIN + "/users/id-1/role-mappings/realm"))
                .andExpect(method(HttpMethod.GET))
                .andRespond(withSuccess(
                        "[{\"id\": \"r-uw\", \"name\": \"UNDERWRITER\"}, {\"id\": \"r-dt\", \"name\": \"PRODUCT_DESIGNER\"},"
                                + " {\"id\": \"r-def\", \"name\": \"default-roles-skyrocket\"}]",
                        MediaType.APPLICATION_JSON));
        server.expect(requestTo(ADMIN + "/roles/BROKER"))
                .andRespond(withSuccess("{\"id\": \"r-br\", \"name\": \"BROKER\"}", MediaType.APPLICATION_JSON));
        server.expect(requestTo(ADMIN + "/users/id-1/role-mappings/realm"))
                .andExpect(method(HttpMethod.POST))
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].name").value("BROKER"))
                .andRespond(withStatus(HttpStatus.NO_CONTENT));
        server.expect(requestTo(ADMIN + "/users/id-1/role-mappings/realm"))
                .andExpect(method(HttpMethod.DELETE))
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].name").value("PRODUCT_DESIGNER"))
                .andRespond(withStatus(HttpStatus.NO_CONTENT));

        directory.update(TENANT, "agent", Set.of("UNDERWRITER", "BROKER"), false);

        server.verify();
    }

    @Test
    void un_conflit_keycloak_devient_resource_already_exists() {
        expectToken();
        server.expect(requestTo(ADMIN + "/users"))
                .andRespond(withStatus(HttpStatus.CONFLICT)
                        .contentType(MediaType.APPLICATION_JSON)
                        .body("{\"errorMessage\": \"User exists with same username\"}"));

        BusinessException error = catchThrowableOfType(BusinessException.class, () -> directory.create(
                TENANT, new NewDirectoryUser("dt", "Diane", "Technique", "dt@exemple.gn", Set.of())));

        assertThat(error.code()).isEqualTo(ErrorCode.RESOURCE_ALREADY_EXISTS);
    }

    @Test
    void keycloak_injoignable_devient_identity_provider_unavailable() {
        server.expect(requestTo(ISSUER + "/protocol/openid-connect/token"))
                .andRespond(withException(new IOException("Connection refused")));

        BusinessException error = catchThrowableOfType(BusinessException.class, () -> directory.users(TENANT));

        assertThat(error.code()).isEqualTo(ErrorCode.IDENTITY_PROVIDER_UNAVAILABLE);
        assertThat(error.code().status()).isEqualTo(503);
        assertThat(error.code().retryable()).isTrue();
    }

    @Test
    void le_jeton_est_reutilise_tant_qu_il_est_valide() {
        expectToken();
        server.expect(ExpectedCount.twice(), requestTo(ADMIN + "/users?username=inconnu&exact=true&briefRepresentation=false"))
                .andRespond(withSuccess("[]", MediaType.APPLICATION_JSON));

        assertThat(directory.user(TENANT, "inconnu")).isEmpty();
        assertThat(directory.user(TENANT, "inconnu")).isEmpty();
        server.verify();
    }
}
