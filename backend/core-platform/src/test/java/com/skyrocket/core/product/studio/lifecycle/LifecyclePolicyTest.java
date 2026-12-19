package com.skyrocket.core.product.studio.lifecycle;

import static com.skyrocket.core.product.studio.lifecycle.StudioAction.APPROVE_CARRIER;
import static com.skyrocket.core.product.studio.lifecycle.StudioAction.APPROVE_LEGAL;
import static com.skyrocket.core.product.studio.lifecycle.StudioAction.PUBLISH;
import static com.skyrocket.core.product.studio.lifecycle.StudioAction.SUBMIT;
import static org.assertj.core.api.Assertions.assertThat;

import com.skyrocket.core.common.security.Actor;
import com.skyrocket.kernel.error.ErrorCode;
import java.util.Arrays;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;

class LifecyclePolicyTest {

    static final Map<String, Actor> ACTORS = Map.of(
            "DT", new Actor("sub-dt", "dt", Set.of("PRODUCT_DESIGNER")),
            "DJ", new Actor("sub-dj", "dj", Set.of("LEGAL_REVIEWER")),
            "AP", new Actor("sub-ap", "ap", Set.of("RISK_CARRIER")),
            "ADM", new Actor("sub-adm", "adm", Set.of("TENANT_ADMIN")));

    /** Version d'un autre concepteur, visée par d'autres personnes, contrôles au vert, empreintes à jour. */
    static VersionState state(VersionStatus status, boolean thirdPartyCarrier) {
        return new VersionState(
                status, thirdPartyCarrier, "sub-auteur", "sub-auteur", "sub-juriste", "f1", "sub-porteur", "f1", "f1",
                true);
    }

    static Decision decide(StudioAction action, VersionState state, Actor actor) {
        return LifecyclePolicy.decide(action, state, actor);
    }

    @ParameterizedTest(name = "{0} + {1} + {2} → {3}")
    @CsvSource({
        // Brouillon : la DT et l'ADM modifient et soumettent.
        "DRAFT, DT, UPDATE_DEFINITION, ALLOWED",
        "DRAFT, ADM, UPDATE_DEFINITION, ALLOWED",
        "DRAFT, DJ, UPDATE_DEFINITION, ACCESS_DENIED",
        "DRAFT, AP, UPDATE_DEFINITION, ACCESS_DENIED",
        "DRAFT, DT, SUBMIT, ALLOWED",
        "DRAFT, ADM, SUBMIT, ALLOWED",
        "DRAFT, DJ, SUBMIT, ACCESS_DENIED",
        "DRAFT, DJ, APPROVE_LEGAL, INVALID_STATE_TRANSITION",
        "DRAFT, ADM, PUBLISH, INVALID_STATE_TRANSITION",
        // Corrections demandées : retour en édition, nouvelle soumission.
        "CHANGES_REQUESTED, DT, UPDATE_DEFINITION, ALLOWED",
        "CHANGES_REQUESTED, DT, SUBMIT, ALLOWED",
        "CHANGES_REQUESTED, DJ, APPROVE_LEGAL, INVALID_STATE_TRANSITION",
        // Soumise : la DJ vise, rejette ou demande des corrections ; la version est figée.
        "SUBMITTED, DJ, APPROVE_LEGAL, ALLOWED",
        "SUBMITTED, DJ, REQUEST_LEGAL_CHANGES, ALLOWED",
        "SUBMITTED, DJ, REJECT, ALLOWED",
        "SUBMITTED, DT, APPROVE_LEGAL, ACCESS_DENIED",
        "SUBMITTED, ADM, APPROVE_LEGAL, ACCESS_DENIED",
        "SUBMITTED, AP, REJECT, ACCESS_DENIED",
        "SUBMITTED, DT, UPDATE_DEFINITION, INVALID_STATE_TRANSITION",
        "SUBMITTED, DT, SUBMIT, INVALID_STATE_TRANSITION",
        "SUBMITTED, AP, APPROVE_CARRIER, INVALID_STATE_TRANSITION",
        "SUBMITTED, ADM, PUBLISH, INVALID_STATE_TRANSITION",
        // Visée par la DJ, produit porté par un tiers : l'AP vise ou demande des corrections.
        "LEGALLY_APPROVED, AP, APPROVE_CARRIER, ALLOWED",
        "LEGALLY_APPROVED, AP, REQUEST_CARRIER_CHANGES, ALLOWED",
        "LEGALLY_APPROVED, DJ, APPROVE_CARRIER, ACCESS_DENIED",
        "LEGALLY_APPROVED, ADM, PUBLISH, INVALID_STATE_TRANSITION",
        "LEGALLY_APPROVED, DJ, APPROVE_LEGAL, INVALID_STATE_TRANSITION",
        "LEGALLY_APPROVED, DT, UPDATE_DEFINITION, INVALID_STATE_TRANSITION",
        // Visée par le porteur : l'ADM publie.
        "CARRIER_APPROVED, ADM, PUBLISH, ALLOWED",
        "CARRIER_APPROVED, DJ, PUBLISH, ACCESS_DENIED",
        "CARRIER_APPROVED, DT, PUBLISH, ACCESS_DENIED",
        "CARRIER_APPROVED, AP, APPROVE_CARRIER, INVALID_STATE_TRANSITION",
        // Publiée, suspendue, retirée : l'ADM suspend, réactive, retire.
        "PUBLISHED, ADM, SUSPEND, ALLOWED",
        "PUBLISHED, ADM, RETIRE, ALLOWED",
        "PUBLISHED, ADM, REACTIVATE, INVALID_STATE_TRANSITION",
        "PUBLISHED, ADM, PUBLISH, INVALID_STATE_TRANSITION",
        "PUBLISHED, DT, SUSPEND, ACCESS_DENIED",
        "PUBLISHED, DT, UPDATE_DEFINITION, INVALID_STATE_TRANSITION",
        "SUSPENDED, ADM, REACTIVATE, ALLOWED",
        "SUSPENDED, ADM, RETIRE, ALLOWED",
        "SUSPENDED, ADM, SUSPEND, INVALID_STATE_TRANSITION",
        "SUSPENDED, DJ, REACTIVATE, ACCESS_DENIED",
        "RETIRED, ADM, REACTIVATE, INVALID_STATE_TRANSITION",
        "RETIRED, ADM, RETIRE, INVALID_STATE_TRANSITION",
        "RETIRED, ADM, SUSPEND, INVALID_STATE_TRANSITION"
    })
    void matrice_des_droits_et_des_transitions(
            VersionStatus status, String actor, StudioAction action, String expected) {
        Decision decision = decide(action, state(status, true), ACTORS.get(actor));

        assertThat(decision.action()).isEqualTo(action);
        if ("ALLOWED".equals(expected)) {
            assertThat(decision.allowed()).isTrue();
            assertThat(decision.reason()).isNull();
        } else {
            assertThat(decision.allowed()).isFalse();
            assertThat(decision.reason()).isEqualTo(ErrorCode.valueOf(expected));
            assertThat(decision.explanation().in("fr")).isNotBlank();
            assertThat(decision.explanation().in("en")).isNotBlank().isNotEqualTo(decision.explanation().in("fr"));
        }
    }

    @Test
    void une_version_rejetee_n_autorise_plus_rien() {
        VersionState rejected = state(VersionStatus.REJECTED, true);

        for (Actor actor : ACTORS.values()) {
            assertThat(LifecyclePolicy.decideAll(rejected, actor)).noneMatch(Decision::allowed);
        }
    }

    @Test
    void l_auteur_ou_le_soumissionnaire_ne_vise_pas_sa_propre_version() {
        Actor author = new Actor("sub-auteur", "auteur", Set.of("PRODUCT_DESIGNER", "LEGAL_REVIEWER", "RISK_CARRIER"));
        VersionState submittedByOther = new VersionState(
                VersionStatus.SUBMITTED, true, "sub-autre", "sub-auteur", null, null, null, null, "f1", true);

        assertThat(decide(APPROVE_LEGAL, state(VersionStatus.SUBMITTED, true), author).reason())
                .isEqualTo(ErrorCode.SEPARATION_OF_DUTIES);
        assertThat(decide(APPROVE_LEGAL, submittedByOther, author).reason()).isEqualTo(ErrorCode.SEPARATION_OF_DUTIES);
        assertThat(decide(APPROVE_CARRIER, state(VersionStatus.LEGALLY_APPROVED, true), author).reason())
                .isEqualTo(ErrorCode.SEPARATION_OF_DUTIES);
    }

    @Test
    void le_juriste_qui_a_vise_ne_vise_pas_pour_le_porteur() {
        Actor both = new Actor("sub-juriste", "juriste", Set.of("LEGAL_REVIEWER", "RISK_CARRIER"));

        assertThat(decide(APPROVE_CARRIER, state(VersionStatus.LEGALLY_APPROVED, true), both).reason())
                .isEqualTo(ErrorCode.SEPARATION_OF_DUTIES);
    }

    @Test
    void l_auteur_d_un_visa_ne_publie_pas() {
        Actor lawyerAdmin = new Actor("sub-juriste", "juriste", Set.of("LEGAL_REVIEWER", "TENANT_ADMIN"));
        Actor carrierAdmin = new Actor("sub-porteur", "porteur", Set.of("RISK_CARRIER", "TENANT_ADMIN"));

        Decision decision = decide(PUBLISH, state(VersionStatus.CARRIER_APPROVED, true), lawyerAdmin);
        assertThat(decision.reason()).isEqualTo(ErrorCode.SEPARATION_OF_DUTIES);
        assertThat(decision.explanation().in("en")).isNotBlank();
        assertThat(decide(PUBLISH, state(VersionStatus.CARRIER_APPROVED, true), carrierAdmin).reason())
                .isEqualTo(ErrorCode.SEPARATION_OF_DUTIES);
    }

    @Test
    void sans_porteur_tiers_l_administration_publie_des_le_visa_juridique() {
        Actor admin = ACTORS.get("ADM");

        assertThat(decide(PUBLISH, state(VersionStatus.LEGALLY_APPROVED, false), admin).allowed()).isTrue();
        Decision withCarrier = decide(PUBLISH, state(VersionStatus.LEGALLY_APPROVED, true), admin);
        assertThat(withCarrier.reason()).isEqualTo(ErrorCode.INVALID_STATE_TRANSITION);
        assertThat(withCarrier.explanation().in("en")).containsIgnoringCase("carrier");
    }

    @Test
    void sans_porteur_tiers_il_n_y_a_pas_de_visa_du_porteur() {
        Decision decision = decide(APPROVE_CARRIER, state(VersionStatus.LEGALLY_APPROVED, false), ACTORS.get("AP"));

        assertThat(decision.reason()).isEqualTo(ErrorCode.INVALID_STATE_TRANSITION);
        assertThat(decision.explanation().in("en")).containsIgnoringCase("third-party");
    }

    @Test
    void publier_exige_que_la_definition_n_ait_pas_change_depuis_les_visas() {
        Actor admin = ACTORS.get("ADM");
        VersionState changed = new VersionState(
                VersionStatus.CARRIER_APPROVED, true, "a", "a", "j", "f1", "p", "f1", "f2", true);
        VersionState carrierOnStale = new VersionState(
                VersionStatus.CARRIER_APPROVED, true, "a", "a", "j", "f2", "p", "f1", "f2", true);
        VersionState noCarrierChanged = new VersionState(
                VersionStatus.LEGALLY_APPROVED, false, "a", "a", "j", "f1", null, null, "f2", true);

        assertThat(decide(PUBLISH, changed, admin).reason()).isEqualTo(ErrorCode.APPROVAL_FINGERPRINT_MISMATCH);
        assertThat(decide(PUBLISH, carrierOnStale, admin).reason()).isEqualTo(ErrorCode.APPROVAL_FINGERPRINT_MISMATCH);
        assertThat(decide(PUBLISH, noCarrierChanged, admin).reason())
                .isEqualTo(ErrorCode.APPROVAL_FINGERPRINT_MISMATCH);
    }

    @Test
    void soumettre_exige_des_controles_au_vert_le_role_est_verifie_avant() {
        VersionState failing = new VersionState(
                VersionStatus.DRAFT, true, "sub-dt", null, null, null, null, null, "f1", false);

        Decision decision = decide(SUBMIT, failing, ACTORS.get("DT"));
        assertThat(decision.reason()).isEqualTo(ErrorCode.PRODUCT_CHECKS_FAILED);
        assertThat(decision.explanation().in("en")).isNotBlank();
        assertThat(decide(SUBMIT, failing, ACTORS.get("DJ")).reason()).isEqualTo(ErrorCode.ACCESS_DENIED);
    }

    @Test
    void toutes_les_actions_sont_decidees_dans_l_ordre() {
        assertThat(LifecyclePolicy.decideAll(state(VersionStatus.DRAFT, true), ACTORS.get("DT")))
                .extracting(Decision::action)
                .containsExactly(StudioAction.values());
    }

    @ParameterizedTest
    @EnumSource(value = StudioAction.class, names = "UPDATE_DEFINITION", mode = EnumSource.Mode.EXCLUDE)
    void chaque_transition_a_un_statut_cible(StudioAction action) {
        VersionStatus expected = switch (action) {
            case SUBMIT -> VersionStatus.SUBMITTED;
            case REQUEST_LEGAL_CHANGES, REQUEST_CARRIER_CHANGES -> VersionStatus.CHANGES_REQUESTED;
            case APPROVE_LEGAL -> VersionStatus.LEGALLY_APPROVED;
            case REJECT -> VersionStatus.REJECTED;
            case APPROVE_CARRIER -> VersionStatus.CARRIER_APPROVED;
            case PUBLISH, REACTIVATE -> VersionStatus.PUBLISHED;
            case SUSPEND -> VersionStatus.SUSPENDED;
            case RETIRE -> VersionStatus.RETIRED;
            case UPDATE_DEFINITION -> throw new IllegalStateException();
        };

        assertThat(LifecyclePolicy.target(action)).isEqualTo(expected);
    }

    @Test
    void les_actions_portent_leur_gabarit_leur_chemin_et_leur_methode() {
        assertThat(Arrays.stream(StudioAction.values()).map(StudioAction::templateName))
                .containsExactly(
                        "updateDefinition", "submit", "requestLegalChanges", "approveLegal", "reject", "approveCarrier",
                        "requestCarrierChanges", "publish", "suspend", "reactivate", "retire");
        assertThat(StudioAction.UPDATE_DEFINITION.method()).isEqualTo("PUT");
        assertThat(StudioAction.UPDATE_DEFINITION.relativePath()).isEqualTo("definition");
        assertThat(StudioAction.REQUEST_LEGAL_CHANGES.relativePath()).isEqualTo("legal-review/request-changes");
        assertThat(StudioAction.APPROVE_CARRIER.relativePath()).isEqualTo("carrier-review/approve");
        assertThat(StudioAction.PUBLISH.method()).isEqualTo("POST");
    }
}
