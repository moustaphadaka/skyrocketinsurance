package com.skyrocket.core.common.tenancy;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.skyrocket.core.support.IntegrationTest;
import com.skyrocket.core.support.OwnerDatabase;
import com.zaxxer.hikari.HikariDataSource;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;

class TenantIsolationTest extends IntegrationTest {

    static final UUID TENANT_A = UUID.fromString("0193f6d0-0000-7000-8000-0000000000a1");
    static final UUID TENANT_B = UUID.fromString("0193f6d0-0000-7000-8000-0000000000b1");

    @Autowired
    JdbcClient jdbc;

    /** Après le démarrage du contexte, donc après les migrations ; idempotent. */
    @BeforeEach
    void seed() {
        OwnerDatabase.execute(
                """
                insert into org.tenant (id, code, name) values
                  ('%s', 'ISO-A', 'Locataire A'), ('%s', 'ISO-B', 'Locataire B')
                on conflict do nothing
                """.formatted(TENANT_A, TENANT_B),
                """
                insert into product.product (tenant_id, code, line_of_business, jurisdiction, name) values
                  ('%s', 'ISO-AUTO-A', 'AUTOMOBILE', 'GN', '{"fr": "Auto A", "en": "Car A"}'),
                  ('%s', 'ISO-AUTO-B', 'AUTOMOBILE', 'GN', '{"fr": "Auto B", "en": "Car B"}')
                on conflict do nothing
                """.formatted(TENANT_A, TENANT_B));
    }

    private List<String> isolationProductCodes() {
        return jdbc.sql("select code from product.product where code like 'ISO-%' order by code")
                .query(String.class)
                .list();
    }

    @Test
    void un_locataire_ne_voit_que_ses_donnees() {
        assertThat(TenantContext.callAs(TENANT_A, this::isolationProductCodes)).containsExactly("ISO-AUTO-A");
        assertThat(TenantContext.callAs(TENANT_B, this::isolationProductCodes)).containsExactly("ISO-AUTO-B");
    }

    @Test
    void sans_locataire_aucune_donnee_n_est_visible() {
        assertThat(isolationProductCodes()).isEmpty();
    }

    @Test
    void une_connexion_reutilisee_sans_locataire_ne_voit_plus_rien() {
        var postgres = IntegrationTest.POSTGRES;
        try (HikariDataSource pool = new HikariDataSource()) {
            pool.setJdbcUrl(postgres.getJdbcUrl());
            pool.setUsername(APP_USER);
            pool.setPassword(APP_PASSWORD);
            pool.setMaximumPoolSize(1);
            JdbcClient single = JdbcClient.create(new TenantAwareDataSource(pool));
            String sql = "select count(*) from product.product where code like 'ISO-%'";

            Long seenByA = TenantContext.callAs(TENANT_A, () -> single.sql(sql).query(Long.class).single());
            Long seenAfterwards = single.sql(sql).query(Long.class).single();

            assertThat(seenByA).isEqualTo(1L);
            assertThat(seenAfterwards).isZero();
        }
    }

    @Test
    void le_role_applicatif_seul_ne_contourne_pas_l_isolation() throws Exception {
        var postgres = IntegrationTest.POSTGRES;
        try (Connection raw = DriverManager.getConnection(postgres.getJdbcUrl(), APP_USER, APP_PASSWORD);
                ResultSet rs = raw.createStatement().executeQuery("select count(*) from product.product")) {
            rs.next();
            assertThat(rs.getLong(1)).isZero();
        }
        try (Connection owner = OwnerDatabase.connect();
                ResultSet rs = owner.createStatement()
                        .executeQuery("select rolsuper, rolbypassrls from pg_roles where rolname = '" + APP_USER + "'")) {
            assertThat(rs.next()).isTrue();
            assertThat(rs.getBoolean("rolsuper")).isFalse();
            assertThat(rs.getBoolean("rolbypassrls")).isFalse();
        }
    }

    @Test
    void un_locataire_ne_peut_pas_ecrire_pour_un_autre() {
        assertThatThrownBy(() -> TenantContext.callAs(TENANT_A, () -> jdbc.sql(
                                """
                                insert into product.product (tenant_id, code, line_of_business, jurisdiction, name)
                                values (:tenant, 'ISO-INTRUS', 'AUTOMOBILE', 'GN', '{"fr": "Intrus"}')
                                """)
                        .param("tenant", TENANT_B)
                        .update()))
                .hasMessageContaining("row-level security");
    }
}
