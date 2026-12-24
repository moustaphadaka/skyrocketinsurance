package com.skyrocket.core.org;

import static com.skyrocket.core.common.tenancy.TenantContext.callAs;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;

import com.skyrocket.core.support.IntegrationTest;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.dao.OptimisticLockingFailureException;

/** Organisation d'un locataire (§3.3) : entités, arbre, marque, rattachements, isolation par locataire. */
class OrgRepositoryTest extends IntegrationTest {

    @Autowired
    OrgRepository org;

    UUID tenant;

    @BeforeEach
    void tenant() {
        tenant = OrgFixtures.tenant();
    }

    private Organization organization(String code, OrganizationKind kind, String parent) {
        return new Organization(null, code, "Organisation " + code, kind, "DIST", parent, OrganizationStatus.ACTIVE, 0);
    }

    @Test
    void une_organisation_creee_se_relit_avec_son_parent_et_son_entite() {
        callAs(tenant, () -> {
            org.insert(organization("SIEGE", OrganizationKind.HEAD_OFFICE, null));
            Organization agency = org.insert(organization("AG-1", OrganizationKind.AGENCY, "SIEGE"));
            assertThat(agency.id()).isNotNull();
            assertThat(agency.version()).isZero();
            return null;
        });

        Organization read = callAs(tenant, () -> org.organization("AG-1").orElseThrow());

        assertThat(read.parent()).isEqualTo("SIEGE");
        assertThat(read.legalEntity()).isEqualTo("DIST");
        assertThat(read.kind()).isEqualTo(OrganizationKind.AGENCY);
        assertThat(read.status()).isEqualTo(OrganizationStatus.ACTIVE);
        assertThat(callAs(tenant, org::organizations))
                .extracting(Organization::code, Organization::parent)
                .containsExactlyInAnyOrder(tuple("SIEGE", null), tuple("AG-1", "SIEGE"));
        assertThat(callAs(tenant, org::legalEntities))
                .extracting(LegalEntity::code, LegalEntity::role)
                .containsExactly(tuple("CARR", EntityRole.CARRIER), tuple("DIST", EntityRole.DISTRIBUTOR));
        assertThat(callAs(tenant, () -> org.legalEntity("DIST").orElseThrow().currency())).isEqualTo("GNF");
    }

    @Test
    void une_mise_a_jour_sur_une_version_perimee_echoue() {
        Organization created = callAs(tenant, () -> org.insert(organization("SIEGE", OrganizationKind.HEAD_OFFICE, null)));
        Organization renamed = new Organization(created.id(), "SIEGE", "Siège social", created.kind(), "DIST", null,
                OrganizationStatus.ACTIVE, created.version());

        Organization updated = callAs(tenant, () -> org.update(renamed, 0));

        assertThat(updated.version()).isEqualTo(1);
        assertThat(updated.name()).isEqualTo("Siège social");
        assertThatThrownBy(() -> callAs(tenant, () -> org.update(renamed, 0)))
                .isInstanceOf(OptimisticLockingFailureException.class);
    }

    @Test
    void un_code_d_organisation_est_unique_dans_le_locataire() {
        callAs(tenant, () -> org.insert(organization("SIEGE", OrganizationKind.HEAD_OFFICE, null)));

        assertThatThrownBy(() -> callAs(tenant, () -> org.insert(organization("SIEGE", OrganizationKind.AGENCY, null))))
                .isInstanceOf(DuplicateKeyException.class);
    }

    @Test
    void un_locataire_ne_voit_pas_l_organisation_d_un_autre() {
        UUID other = OrgFixtures.tenant();
        callAs(other, () -> org.insert(organization("SIEGE", OrganizationKind.HEAD_OFFICE, null)));

        assertThat(callAs(tenant, org::organizations)).isEmpty();
        assertThat(callAs(tenant, () -> org.organization("SIEGE"))).isEmpty();
        // Le même code reste libre pour le second locataire.
        assertThat(callAs(tenant, () -> org.insert(organization("SIEGE", OrganizationKind.HEAD_OFFICE, null))).code())
                .isEqualTo("SIEGE");
    }

    @Test
    void la_marque_absente_puis_enregistree_incremente_sa_version() {
        assertThat(callAs(tenant, org::brand)).isEmpty();

        Brand first = callAs(tenant, () -> org.saveBrand(new Brand("Assureur", "#0B3D91", 0), 0));
        Brand second = callAs(tenant, () -> org.saveBrand(new Brand("Assureur GN", "#AA0000", 0), first.version()));

        assertThat(first.version()).isEqualTo(1);
        assertThat(second.version()).isEqualTo(2);
        assertThat(callAs(tenant, () -> org.brand().orElseThrow().displayName())).isEqualTo("Assureur GN");
        assertThatThrownBy(() -> callAs(tenant, () -> org.saveBrand(new Brand("X", "#000000", 0), first.version())))
                .isInstanceOf(OptimisticLockingFailureException.class);
    }

    @Test
    void rattacher_un_utilisateur_remplace_son_rattachement() {
        callAs(tenant, () -> {
            org.insert(organization("SIEGE", OrganizationKind.HEAD_OFFICE, null));
            org.insert(organization("AG-1", OrganizationKind.AGENCY, "SIEGE"));
            org.attach("agent.un", "SIEGE");
            org.attach("agent.un", "AG-1");
            org.attach("agent.deux", "SIEGE");
            return null;
        });

        assertThat(callAs(tenant, () -> org.attachment("agent.un"))).contains("AG-1");
        assertThat(callAs(tenant, () -> org.attachment("inconnu"))).isEmpty();
        assertThat(callAs(tenant, org::attachments)).isEqualTo(Map.of("agent.un", "AG-1", "agent.deux", "SIEGE"));
    }
}
