package com.skyrocket.core.org;

import static org.assertj.core.api.Assertions.assertThat;

import com.skyrocket.core.common.tenancy.TenantContext;
import com.skyrocket.core.support.IntegrationTest;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** Organisation du vendeur (§3.2, §5.8) : les intermédiaires touchent une commission, le siège vend en direct. */
class IntermediariesTest extends IntegrationTest {

    @Autowired
    OrgRepository org;

    @Autowired
    Intermediaries intermediaries;

    UUID tenant;

    @BeforeEach
    void tenant() {
        tenant = OrgFixtures.tenant();
        TenantContext.callAs(tenant, () -> {
            org.insert(new Organization(null, "SIEGE", "Siège", OrganizationKind.HEAD_OFFICE, "DIST", null,
                    OrganizationStatus.ACTIVE, 0));
            org.insert(new Organization(null, "DIR-1", "Direction commerciale", OrganizationKind.DIRECTION, "DIST",
                    "SIEGE", OrganizationStatus.ACTIVE, 0));
            org.insert(new Organization(null, "AG-1", "Agent général Kaloum", OrganizationKind.GENERAL_AGENT, "DIST",
                    "DIR-1", OrganizationStatus.ACTIVE, 0));
            org.attach("awa", "AG-1");
            org.attach("mamadou", "SIEGE");
            org.attach("fatou", "DIR-1");
            return null;
        });
    }

    @Test
    void le_vendeur_d_un_agent_general() {
        assertThat(TenantContext.callAs(tenant, () -> intermediaries.seller("awa")))
                .contains(new Intermediary("AG-1", "Agent général Kaloum", OrganizationKind.GENERAL_AGENT));
        assertThat(TenantContext.callAs(tenant, () -> intermediaries.organization("AG-1")))
                .contains(new Intermediary("AG-1", "Agent général Kaloum", OrganizationKind.GENERAL_AGENT));
    }

    @Test
    void un_vendeur_du_siege_vend_en_direct() {
        assertThat(TenantContext.callAs(tenant, () -> intermediaries.seller("mamadou"))).isEmpty();
        assertThat(TenantContext.callAs(tenant, () -> intermediaries.seller("fatou"))).isEmpty();
        assertThat(TenantContext.callAs(tenant, () -> intermediaries.organization("DIR-1"))).isEmpty();
        assertThat(TenantContext.callAs(tenant, () -> intermediaries.organizationOf("mamadou"))).contains("SIEGE");
    }

    @Test
    void un_utilisateur_sans_rattachement() {
        assertThat(TenantContext.callAs(tenant, () -> intermediaries.seller("inconnu"))).isEmpty();
        assertThat(TenantContext.callAs(tenant, () -> intermediaries.organizationOf("inconnu"))).isEmpty();
        assertThat(TenantContext.callAs(tenant, () -> intermediaries.organization("NULLE"))).isEmpty();
    }
}
