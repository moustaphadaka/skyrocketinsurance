package com.skyrocket.core.product;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.contains;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.skyrocket.core.support.IntegrationTest;
import com.skyrocket.core.support.OwnerDatabase;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;

/**
 * Le profil {@code dev} amorce le locataire SKYROCKET et ses trois produits publiés, modèle tarifaire et jeux
 * de tests compris : les sept contrôles passent. Exécuté sur une
 * base dédiée : l'historique Flyway de la base partagée par les autres tests reste sans données de dev.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("dev")
class DevSeedTest {

    static final String DATABASE = "skyrocket_dev_seed";
    static final String DEV_TENANT = "0193f6d0-0000-7000-8000-000000000001";

    @Autowired
    MockMvc mvc;

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        createDatabaseOnce();
        var postgres = IntegrationTest.POSTGRES;
        String url = "jdbc:postgresql://%s:%d/%s".formatted(postgres.getHost(), postgres.getMappedPort(5432), DATABASE);
        registry.add("spring.datasource.url", () -> url);
        registry.add("spring.datasource.username", () -> IntegrationTest.APP_USER);
        registry.add("spring.datasource.password", () -> IntegrationTest.APP_PASSWORD);
        registry.add("spring.flyway.url", () -> url);
        registry.add("spring.flyway.user", postgres::getUsername);
        registry.add("spring.flyway.password", postgres::getPassword);
    }

    private static void createDatabaseOnce() {
        try (Connection owner = OwnerDatabase.connect();
                ResultSet rs = owner.createStatement()
                        .executeQuery("select 1 from pg_database where datname = '" + DATABASE + "'")) {
            if (!rs.next()) {
                owner.createStatement().execute("create database " + DATABASE);
            }
        } catch (SQLException e) {
            throw new IllegalStateException(e);
        }
    }

    @Test
    void le_profil_dev_amorce_trois_produits_publies_pour_skyrocket() throws Exception {
        mvc.perform(get("/api/v1/catalog/products").with(jwt().jwt(token -> token.claim("tenant_id", DEV_TENANT))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[*].code").value(contains("AUTO-PART-GN", "DEUX-TROIS-ROUES-GN", "MRH-GN")))
                .andExpect(jsonPath("$.items[*].currentVersion.number").value(contains("0.1", "0.1", "0.1")))
                .andExpect(jsonPath("$.items[0].name").value("Auto Particulier Guinée"));
    }

    @Test
    void les_definitions_de_demonstration_passent_tous_les_controles() throws Exception {
        Map<String, List<String>> plans = Map.of(
                "AUTO-PART-GN", List.of("TIERS", "TIERS_PLUS", "TOUS_RISQUES"),
                "DEUX-TROIS-ROUES-GN", List.of("TIERS", "TIERS_PLUS"),
                "MRH-GN", List.of("ESSENTIELLE", "CONFORT"));
        for (Map.Entry<String, List<String>> product : plans.entrySet()) {
            mvc.perform(get("/api/v1/product-studio/products/" + product.getKey() + "/versions/0.1")
                            .with(jwt().jwt(token -> token.claim("tenant_id", DEV_TENANT)
                                    .claim("realm_access", Map.of("roles", List.of("TENANT_ADMIN"))))))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.checksPassed").value(true))
                    .andExpect(jsonPath("$.definition.name.en").isString())
                    .andExpect(jsonPath("$.definition.pricing.tests[0].code").isString())
                    .andExpect(jsonPath("$.definition.plans[*].code").value(contains(product.getValue().toArray(String[]::new))))
                    .andExpect(jsonPath("$.approvals.legal").doesNotExist());
        }
    }

    @Test
    void les_produits_de_dev_portent_un_bareme() throws Exception {
        Map<String, List<String>> first = Map.of(
                "AUTO-PART-GN", List.of("8", "10"),
                "DEUX-TROIS-ROUES-GN", List.of("8", "10"),
                "MRH-GN", List.of("18", "20"));
        for (Map.Entry<String, List<String>> product : first.entrySet()) {
            mvc.perform(get("/api/v1/product-studio/products/" + product.getKey() + "/versions/0.1")
                            .with(jwt().jwt(token -> token.claim("tenant_id", DEV_TENANT)
                                    .claim("realm_access", Map.of("roles", List.of("TENANT_ADMIN"))))))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.definition.coverages[0].commissions[*].channel")
                            .value(contains("GENERAL_AGENT", "BROKER")))
                    .andExpect(jsonPath("$.definition.coverages[0].commissions[*].percent")
                            .value(contains(product.getValue().toArray(String[]::new))))
                    .andExpect(jsonPath("$.checksPassed").value(true));
        }
        mvc.perform(get("/api/v1/product-studio/products/AUTO-PART-GN/versions/0.1")
                        .with(jwt().jwt(token -> token.claim("tenant_id", DEV_TENANT)
                                .claim("realm_access", Map.of("roles", List.of("TENANT_ADMIN"))))))
                .andExpect(jsonPath("$.definition.coverages[1].commissions[*].percent").value(contains("15", "18")));
    }

    @Test
    void les_intermediaires_de_dev_portent_leur_regle_d_acquisition() throws Exception {
        Map<String, String> rules = Map.of("AG-KALOUM", "ISSUANCE", "CO-ATLAS", "COLLECTION");
        for (Map.Entry<String, String> rule : rules.entrySet()) {
            mvc.perform(get("/api/v1/delegations").param("holderType", "ORGANIZATION").param("holder", rule.getKey())
                            .with(jwt().jwt(token -> token.claim("tenant_id", DEV_TENANT)
                                    .claim("realm_access", Map.of("roles", List.of("TENANT_ADMIN"))))))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.items[0].status").value("APPROVED"))
                    .andExpect(jsonPath("$.items[0].commission.acquisition").value(rule.getValue()));
        }
    }

    @Test
    void l_auto_de_demonstration_se_declare_par_son_questionnaire() throws Exception {
        mvc.perform(get("/api/v1/catalog/products/AUTO-PART-GN/versions/0.1/offer")
                        .with(jwt().jwt(token -> token.claim("tenant_id", DEV_TENANT).claim("preferred_username", "agent")
                                .claim("realm_access", Map.of("roles", List.of("UNDERWRITER"))))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.questionnaire.steps[*].code")
                        .value(contains("BESOIN", "VEHICULE", "CIRCULATION", "CONDITIONS")))
                .andExpect(jsonPath("$.questionnaire.steps[*].purpose").value(contains("NEED", "RISK", "RISK", "SALE")))
                .andExpect(jsonPath("$.questionnaire.questions[*].code").value(contains(
                        "usage", "protectionVol", "immatriculation", "puissanceFiscale", "energie", "valeurVenale", "antivol",
                        "antivolMarque", "zone", "transportRemunere", "remise", "fractionnement")))
                .andExpect(jsonPath("$.questionnaire.questions[5].type").value("AMOUNT"))
                .andExpect(jsonPath("$.questionnaire.questions[7].label").value("Marque et modèle de l’antivol"))
                .andExpect(jsonPath("$.questionnaire.questions[7].showIf[0].question").value("antivol"))
                .andExpect(jsonPath("$.questionnaire.questions[7].showIf[0].values[0]").value(true))
                .andExpect(jsonPath("$.questionnaire.questions[9].contractual").value(true))
                .andExpect(jsonPath("$.questionnaire.questions[10].contractual").value(false))
                .andExpect(jsonPath("$.questionnaire.questions[11].step").value("CONDITIONS"))
                .andExpect(jsonPath("$.questionnaire.questions[11].required").value(true))
                .andExpect(jsonPath("$.questionnaire.questions[11].options[*].value")
                        .value(contains("ANNUEL", "SEMESTRIEL", "TRIMESTRIEL")));
    }

    @Test
    void le_profil_dev_amorce_le_compte_marchand_et_le_compte_bancaire_du_distributeur() throws Exception {
        try (Connection owner = connectDev();
                ResultSet merchant = owner.createStatement().executeQuery(
                        "select method || ':' || holder_kind || ':' || account_code from billing.merchant_account"
                                + " where tenant_id = '" + DEV_TENANT + "' order by method")) {
            assertThat(merchant.next()).isTrue();
            assertThat(merchant.getString(1)).isEqualTo("BANK:DISTRIBUTOR:GN-BANK-DEV-0001");
            assertThat(merchant.next()).isTrue();
            assertThat(merchant.getString(1)).isEqualTo("ORANGE_MONEY:DISTRIBUTOR:OM-GN-DEV-0001");
            assertThat(merchant.next()).isFalse();
        }
    }

    @Test
    void le_profil_dev_amorce_l_organisation_de_skyrocket_guinee() throws Exception {
        try (Connection owner = connectDev();
                ResultSet entities = owner.createStatement().executeQuery(
                        "select string_agg(code || ':' || role, ',' order by code) from org.legal_entity where tenant_id = '"
                                + DEV_TENANT + "'")) {
            entities.next();
            assertThat(entities.getString(1)).isEqualTo("PORTEUR-GN:CARRIER,SKYROCKET-GN:DISTRIBUTOR");
        }
        try (Connection owner = connectDev();
                ResultSet organizations = owner.createStatement().executeQuery(
                        "select count(*) from org.organization where tenant_id = '" + DEV_TENANT + "'")) {
            organizations.next();
            assertThat(organizations.getInt(1)).isEqualTo(8);
        }
        try (Connection owner = connectDev();
                ResultSet agent = owner.createStatement().executeQuery("""
                        select o.code from org.user_account u join org.organization o on o.id = u.organization_id
                        where u.username = 'agent'
                        """)) {
            agent.next();
            assertThat(agent.getString(1)).isEqualTo("AG-KALOUM");
        }
        try (Connection owner = connectDev();
                ResultSet underwriter = owner.createStatement().executeQuery("""
                        select o.code from org.user_account u join org.organization o on o.id = u.organization_id
                        where u.username = 'souscripteur'
                        """)) {
            underwriter.next();
            assertThat(underwriter.getString(1)).isEqualTo("SIEGE");
        }
        try (Connection owner = connectDev();
                ResultSet delegations = owner.createStatement().executeQuery(
                        "select count(*) from org.delegation where status = 'APPROVED'")) {
            delegations.next();
            assertThat(delegations.getInt(1)).isEqualTo(5);
        }
    }

    private static Connection connectDev() throws SQLException {
        var postgres = IntegrationTest.POSTGRES;
        return java.sql.DriverManager.getConnection(
                "jdbc:postgresql://%s:%d/%s".formatted(postgres.getHost(), postgres.getMappedPort(5432), DATABASE),
                postgres.getUsername(), postgres.getPassword());
    }
}
