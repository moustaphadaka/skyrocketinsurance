package com.skyrocket.core.product.studio.lifecycle;

import static com.skyrocket.core.product.studio.lifecycle.StudioAction.APPROVE_CARRIER;
import static com.skyrocket.core.product.studio.lifecycle.StudioAction.APPROVE_LEGAL;
import static com.skyrocket.core.product.studio.lifecycle.StudioAction.PUBLISH;
import static com.skyrocket.core.product.studio.lifecycle.StudioAction.REJECT;
import static com.skyrocket.core.product.studio.lifecycle.StudioAction.SUBMIT;
import static org.assertj.core.api.Assertions.assertThat;

import com.skyrocket.core.common.security.Actor;
import java.util.Set;
import org.junit.jupiter.api.Test;

/** Recours de l'administrateur au nom des valideurs du circuit (ADR-0049). */
class LifecyclePolicyOnBehalfTest {

    static final Actor ADMIN = new Actor("sub-adm", "adm", Set.of("TENANT_ADMIN"));
    static final Actor ADMIN_LAWYER = new Actor("sub-adm", "adm", Set.of("TENANT_ADMIN", "LEGAL_REVIEWER"));
    static final Actor DESIGNER = new Actor("sub-dt", "dt", Set.of("PRODUCT_DESIGNER"));

    /** Version d'un autre concepteur, visée par d'autres personnes, contrôles au vert, empreintes à jour. */
    static VersionState state(VersionStatus status, boolean thirdPartyCarrier) {
        return new VersionState(
                status, thirdPartyCarrier, "sub-auteur", "sub-auteur", "sub-juriste", "f1", "sub-porteur", "f1", "f1",
                true);
    }

    @Test
    void l_administrateur_vise_au_nom_de_la_direction_juridique() {
        OnBehalfDecision decision =
                LifecyclePolicy.decideOnBehalf(APPROVE_LEGAL, state(VersionStatus.SUBMITTED, false), ADMIN);

        assertThat(decision).isEqualTo(new OnBehalfDecision(APPROVE_LEGAL, true, "LEGAL_REVIEWER", false));
    }

    @Test
    void l_administrateur_auteur_vise_quatre_yeux_leves() {
        VersionState own = new VersionState(
                VersionStatus.SUBMITTED, false, "sub-adm", "sub-adm", null, null, null, null, "f1", true);

        OnBehalfDecision decision = LifecyclePolicy.decideOnBehalf(APPROVE_LEGAL, own, ADMIN);

        assertThat(decision.allowed()).isTrue();
        assertThat(decision.onBehalfOf()).isEqualTo("LEGAL_REVIEWER");
        assertThat(decision.fourEyesLifted()).isTrue();
    }

    @Test
    void un_administrateur_juriste_n_a_pas_de_recours() {
        OnBehalfDecision decision =
                LifecyclePolicy.decideOnBehalf(APPROVE_LEGAL, state(VersionStatus.SUBMITTED, false), ADMIN_LAWYER);

        assertThat(LifecyclePolicy.decide(APPROVE_LEGAL, state(VersionStatus.SUBMITTED, false), ADMIN_LAWYER).allowed())
                .isTrue();
        assertThat(decision.allowed()).isFalse();
    }

    @Test
    void le_recours_ne_leve_ni_l_etat_ni_les_controles_ni_les_empreintes() {
        assertThat(LifecyclePolicy.decideOnBehalf(APPROVE_LEGAL, state(VersionStatus.DRAFT, false), ADMIN).allowed())
                .isFalse();
        VersionState changed = new VersionState(
                VersionStatus.LEGALLY_APPROVED, false, "sub-auteur", "sub-auteur", "sub-adm", "f1", null, null, "f2",
                true);
        assertThat(LifecyclePolicy.decideOnBehalf(PUBLISH, changed, ADMIN).allowed()).isFalse();
        assertThat(LifecyclePolicy.decideOnBehalf(
                        APPROVE_CARRIER, state(VersionStatus.LEGALLY_APPROVED, false), ADMIN).allowed())
                .isFalse();
    }

    @Test
    void la_publication_au_nom_d_un_autre_administrateur_apres_son_propre_visa() {
        VersionState ownVisa = new VersionState(
                VersionStatus.LEGALLY_APPROVED, false, "sub-auteur", "sub-auteur", "sub-adm", "f1", null, null, "f1",
                true);

        OnBehalfDecision decision = LifecyclePolicy.decideOnBehalf(PUBLISH, ownVisa, ADMIN);

        assertThat(LifecyclePolicy.decide(PUBLISH, ownVisa, ADMIN).allowed()).isFalse();
        assertThat(decision).isEqualTo(new OnBehalfDecision(PUBLISH, true, "TENANT_ADMIN", true));
    }

    @Test
    void la_soumission_n_a_jamais_de_recours() {
        VersionState failing = new VersionState(
                VersionStatus.DRAFT, false, "sub-auteur", null, null, null, null, null, "f1", false);

        assertThat(LifecyclePolicy.decideOnBehalf(SUBMIT, failing, ADMIN).allowed()).isFalse();
    }

    @Test
    void seul_l_administrateur_a_un_recours() {
        assertThat(LifecyclePolicy.decideOnBehalf(REJECT, state(VersionStatus.SUBMITTED, false), DESIGNER).allowed())
                .isFalse();
        assertThat(LifecyclePolicy.decideOnBehalf(REJECT, state(VersionStatus.SUBMITTED, false), ADMIN).allowed())
                .isTrue();
    }

    @Test
    void la_liste_des_recours_suit_l_ordre_des_actions() {
        assertThat(LifecyclePolicy.decideAllOnBehalf(state(VersionStatus.SUBMITTED, false), ADMIN).stream()
                        .filter(OnBehalfDecision::allowed)
                        .map(OnBehalfDecision::action))
                .containsExactly(StudioAction.REQUEST_LEGAL_CHANGES, APPROVE_LEGAL, REJECT);
    }
}
