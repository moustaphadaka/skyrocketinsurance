package com.skyrocket.core.org;

import static com.skyrocket.core.org.PermissionFixture.BOTH;
import static com.skyrocket.core.org.PermissionFixture.TODAY;
import static com.skyrocket.core.org.PermissionFixture.amount;
import static org.assertj.core.api.Assertions.assertThat;

import com.skyrocket.core.org.PermissionDecision.DecisionSource;
import com.skyrocket.core.support.IntegrationTest;
import java.math.BigDecimal;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** « Puis-je ? » : rôle, délégation propre ou de l'organisation, puis convention (§3.5). */
class PermissionServiceTest extends IntegrationTest {

    static final String AUTO = "AUTO-PART-GN";

    @Autowired
    PermissionService permissions;

    @Autowired
    OrgRepository org;

    @Autowired
    DelegationRepository delegations;

    PermissionFixture fixture;

    @BeforeEach
    void fixture() {
        fixture = new PermissionFixture(org, delegations);
    }

    PermissionDecision check(String user, String role, PermissionAction action, String product, String value) {
        return permissions.check(fixture.tenant, fixture.user(user), Set.of(role), action, product,
                value == null ? null : new BigDecimal(value), TODAY);
    }

    @Test
    void sans_le_role_requis_la_reponse_est_non_et_nomme_le_role() {
        PermissionDecision decision = check("agent", "PRODUCT_DESIGNER", PermissionAction.ISSUE, AUTO, "1000");

        assertThat(decision.allowed()).isFalse();
        assertThat(decision.source()).isEqualTo(DecisionSource.ROLE);
        assertThat(decision.reason().in("fr")).contains("UNDERWRITER", "BROKER", "TENANT_ADMIN");
        assertThat(check("sinistres", "UNDERWRITER", PermissionAction.SETTLE_CLAIM, AUTO, "1").source())
                .isEqualTo(DecisionSource.ROLE);
    }

    @Test
    void l_agent_emet_jusqu_au_plafond_de_son_organisation() {
        PermissionDecision within = check("agent", "UNDERWRITER", PermissionAction.ISSUE, AUTO, "300000000");
        PermissionDecision beyond = check("agent", "UNDERWRITER", PermissionAction.ISSUE, AUTO, "350000000");

        assertThat(within.allowed()).isTrue();
        assertThat(within.source()).isEqualTo(DecisionSource.ORGANIZATION);
        assertThat(within.limit()).isEqualByComparingTo("300000000");
        assertThat(beyond.allowed()).isFalse();
        assertThat(beyond.source()).isEqualTo(DecisionSource.ORGANIZATION);
        assertThat(beyond.limit()).isEqualByComparingTo("300000000");
        assertThat(beyond.reason().in("fr")).contains("350000000", "300000000", "organisation AG-1");
        assertThat(check("agent", "UNDERWRITER", PermissionAction.CANCEL, AUTO, null).allowed()).isFalse();
    }

    @Test
    void un_utilisateur_d_une_organisation_fermee_n_herite_plus_d_aucune_delegation() {
        fixture.approve(HolderType.ORGANIZATION, "SIEGE", TODAY,
                new Powers(BOTH, amount("200000000"), amount("5"), 1, true, false, null));
        fixture.close("AG-1");

        PermissionDecision decision = check("agent", "UNDERWRITER", PermissionAction.ISSUE, AUTO, "1000");

        assertThat(decision.allowed()).isFalse();
        assertThat(decision.source()).isEqualTo(DecisionSource.NONE);
        assertThat(permissions.ownDelegation(fixture.tenant, fixture.user("agent"), TODAY)).isEmpty();
    }

    @Test
    void la_delegation_propre_l_emporte_sur_celle_de_l_organisation() {
        fixture.approve(HolderType.USER, fixture.user("agent"), TODAY,
                new Powers(BOTH, amount("100000000"), amount("5"), 0, true, false, null));

        PermissionDecision decision = check("agent", "UNDERWRITER", PermissionAction.ISSUE, AUTO, "150000000");

        assertThat(decision.allowed()).isFalse();
        assertThat(decision.source()).isEqualTo(DecisionSource.USER);
        assertThat(decision.limit()).isEqualByComparingTo("100000000");
    }

    @Test
    void une_delegation_plus_large_que_la_convention_est_bornee_par_la_convention() {
        fixture.approve(HolderType.USER, fixture.user("agent"), TODAY,
                new Powers(BOTH, amount("400000000"), amount("20"), 1, true, false, null));

        PermissionDecision beyond = check("agent", "UNDERWRITER", PermissionAction.GRANT_DISCOUNT, AUTO, "18");
        PermissionDecision within = check("agent", "UNDERWRITER", PermissionAction.GRANT_DISCOUNT, AUTO, "12");

        assertThat(beyond.allowed()).isFalse();
        assertThat(beyond.source()).isEqualTo(DecisionSource.AGREEMENT);
        assertThat(beyond.limit()).isEqualByComparingTo("15");
        assertThat(beyond.reason().in("fr")).isEqualTo("Remise de 18 % au-delà de votre délégation (15 %, convention CONV-1).");
        assertThat(beyond.reason().in("en")).isEqualTo("Discount of 18% beyond your delegation (15%, agreement CONV-1).");
        assertThat(within.allowed()).isTrue();
        assertThat(within.source()).isEqualTo(DecisionSource.AGREEMENT);
        assertThat(within.limit()).isEqualByComparingTo("15");
    }

    @Test
    void un_produit_non_delegue_par_la_convention_est_refuse() {
        fixture.approve(HolderType.USER, fixture.user("agent"), TODAY,
                new Powers(Set.of(AUTO, "VOYAGE-GN"), null, null, 0, true, false, null));

        PermissionDecision decision = check("agent", "UNDERWRITER", PermissionAction.QUOTE, "VOYAGE-GN", null);

        assertThat(decision.allowed()).isFalse();
        assertThat(decision.source()).isEqualTo(DecisionSource.AGREEMENT);
        assertThat(decision.reason().in("fr")).contains("VOYAGE-GN");
        assertThat(check("agent", "UNDERWRITER", PermissionAction.QUOTE, "MRH-GN", null).allowed()).isFalse();
    }

    @Test
    void sans_aucune_delegation_la_reponse_est_non() {
        PermissionDecision decision = check("agent2", "UNDERWRITER", PermissionAction.QUOTE, AUTO, null);

        assertThat(decision.allowed()).isFalse();
        assertThat(decision.source()).isEqualTo(DecisionSource.NONE);
        assertThat(check("inconnu", "UNDERWRITER", PermissionAction.QUOTE, AUTO, null).source())
                .isEqualTo(DecisionSource.NONE);
    }

    @Test
    void l_administrateur_n_est_borne_que_par_la_convention() {
        PermissionDecision within = check("admin", "TENANT_ADMIN", PermissionAction.ISSUE, AUTO, "450000000");
        PermissionDecision beyond = check("admin", "TENANT_ADMIN", PermissionAction.ISSUE, AUTO, "600000000");

        assertThat(within.allowed()).isTrue();
        assertThat(within.source()).isEqualTo(DecisionSource.AGREEMENT);
        assertThat(within.limit()).isEqualByComparingTo("500000000");
        assertThat(beyond.allowed()).isFalse();
        assertThat(beyond.source()).isEqualTo(DecisionSource.AGREEMENT);
    }

    @Test
    void un_courtier_sans_pouvoir_d_emission_ne_peut_pas_emettre() {
        PermissionDecision issue = check("courtier", "BROKER", PermissionAction.ISSUE, AUTO, "1000");

        assertThat(issue.allowed()).isFalse();
        assertThat(issue.source()).isEqualTo(DecisionSource.ORGANIZATION);
        assertThat(check("courtier", "BROKER", PermissionAction.QUOTE, AUTO, null).allowed()).isTrue();
    }

    @Test
    void une_entite_sans_convention_n_est_pas_bornee() {
        PermissionDecision decision = check("porteur", "UNDERWRITER", PermissionAction.ISSUE, AUTO, "1000000000000");

        assertThat(decision.allowed()).isTrue();
        assertThat(decision.source()).isEqualTo(DecisionSource.ORGANIZATION);
        assertThat(decision.limit()).isNull();
    }

    @Test
    void la_date_choisit_la_delegation_en_vigueur() {
        fixture.approve(HolderType.ORGANIZATION, "AG-1", TODAY.plusDays(10),
                new Powers(BOTH, amount("100000000"), amount("10"), 1, true, false, null));

        PermissionDecision today = permissions.check(fixture.tenant, fixture.user("agent"), Set.of("UNDERWRITER"),
                PermissionAction.ISSUE, AUTO, amount("200000000"), TODAY);
        PermissionDecision later = permissions.check(fixture.tenant, fixture.user("agent"), Set.of("UNDERWRITER"),
                PermissionAction.ISSUE, AUTO, amount("200000000"), TODAY.plusDays(10));

        assertThat(today.allowed()).isTrue();
        assertThat(later.allowed()).isFalse();
        assertThat(later.limit()).isEqualByComparingTo("100000000");
    }
}
