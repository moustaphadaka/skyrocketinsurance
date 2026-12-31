package com.skyrocket.core.org;

import static com.skyrocket.core.common.tenancy.TenantContext.callAs;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.catchThrowable;

import com.skyrocket.core.common.security.Actor;
import com.skyrocket.core.support.IntegrationTest;
import com.skyrocket.core.support.OwnerDatabase;
import com.skyrocket.kernel.error.BusinessException;
import com.skyrocket.kernel.error.ErrorCode;
import com.skyrocket.kernel.error.FieldViolation;
import com.skyrocket.kernel.error.LocalizedMessage;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import tools.jackson.databind.json.JsonMapper;

/** Autorisation « au nom de » : rôle, motif et code de l'administrateur, puis avis à la personne remplacée. */
class AdminValidationTest extends IntegrationTest {

    static final Actor ADMIN = new Actor("sub-awa", "awa", Set.of("TENANT_ADMIN"));
    static final Actor AGENT = new Actor("sub-agent", "agent", Set.of("UNDERWRITER"));
    static final String CODE = "48213907";
    static final String REASON = "DJ en congé, visa donné par téléphone";

    @Autowired
    AdminValidation validation;

    @Autowired
    AdminCodeService codes;

    UUID tenant;

    @BeforeEach
    void tenant() {
        tenant = OrgFixtures.tenant();
    }

    private <T> T as(Supplier<T> work) {
        return callAs(tenant, work);
    }

    private BusinessException refusal(Actor actor, OnBehalfRequest request) {
        Throwable thrown = catchThrowable(() -> as(() -> validation.authorize(actor, request)));
        assertThat(thrown).isInstanceOf(BusinessException.class);
        return (BusinessException) thrown;
    }

    private void defineCode() {
        as(() -> codes.define(ADMIN, CODE, null));
    }

    @Test
    void un_administrateur_avec_son_code_et_un_motif_obtient_l_autorisation() {
        defineCode();

        OnBehalfGrant grant = as(() -> validation.authorize(ADMIN, new OnBehalfRequest("  " + REASON + "  ", CODE)));

        assertThat(grant.admin()).isEqualTo("awa");
        assertThat(grant.reason()).isEqualTo(REASON);
        assertThat(grant.details("LEGAL_REVIEWER", true)).containsExactly(
                java.util.Map.entry("onBehalf", true),
                java.util.Map.entry("onBehalfOf", "LEGAL_REVIEWER"),
                java.util.Map.entry("onBehalfReason", REASON),
                java.util.Map.entry("fourEyesLifted", true));
    }

    @Test
    void un_non_administrateur_est_refuse_meme_avec_un_code() {
        defineCode();

        assertThat(refusal(AGENT, new OnBehalfRequest(REASON, CODE)).code()).isEqualTo(ErrorCode.ACCESS_DENIED);
    }

    @Test
    void le_motif_est_obligatoire_et_borne() {
        defineCode();

        assertThat(reasonViolation("   ")).isEqualTo("REQUIRED");
        assertThat(reasonViolation(null)).isEqualTo("REQUIRED");
        assertThat(reasonViolation("court")).isEqualTo("TOO_SHORT");
        assertThat(reasonViolation("x".repeat(501))).isEqualTo("TOO_LONG");
        assertThatCode(() -> as(() -> validation.authorize(ADMIN, new OnBehalfRequest("trop court", CODE))))
                .doesNotThrowAnyException();
        assertThatCode(() -> as(() -> validation.authorize(ADMIN, new OnBehalfRequest("x".repeat(500), CODE))))
                .doesNotThrowAnyException();
        assertThat(failedAttempts()).isZero();
    }

    private String reasonViolation(String reason) {
        BusinessException refused = refusal(ADMIN, new OnBehalfRequest(reason, CODE));
        assertThat(refused.code()).isEqualTo(ErrorCode.VALIDATION_FAILED);
        FieldViolation violation = refused.violations().getFirst();
        assertThat(violation.pointer()).isEqualTo("/onBehalf/reason");
        return violation.code();
    }

    @Test
    void sans_demande_ni_code_la_requete_est_refusee() {
        defineCode();

        BusinessException none = refusal(ADMIN, null);
        assertThat(none.violations().getFirst().pointer()).isEqualTo("/onBehalf");
        BusinessException noCode = refusal(ADMIN, new OnBehalfRequest(REASON, null));
        assertThat(noCode.violations().getFirst().pointer()).isEqualTo("/onBehalf/code");
        assertThat(noCode.violations().getFirst().code()).isEqualTo("REQUIRED");
    }

    @Test
    void sans_code_defini_l_administrateur_est_invite_a_le_definir() {
        assertThat(refusal(ADMIN, new OnBehalfRequest(REASON, CODE)).code()).isEqualTo(ErrorCode.ADMIN_CODE_NOT_SET);
    }

    @Test
    void un_code_faux_donne_les_essais_restants_sous_onBehalf_code() {
        defineCode();

        BusinessException refused = refusal(ADMIN, new OnBehalfRequest(REASON, "11112222"));

        FieldViolation violation = refused.violations().getFirst();
        assertThat(violation.pointer()).isEqualTo("/onBehalf/code");
        assertThat(violation.code()).isEqualTo("INVALID_CODE");
        assertThat(violation.message().in("fr")).isEqualTo("Code incorrect : encore 4 essais.");
        assertThat(failedAttempts()).isEqualTo(1);
    }

    @Test
    void l_avis_ouvre_une_tache_d_information_sans_l_administrateur() {
        defineCode();
        OnBehalfGrant grant = as(() -> validation.authorize(ADMIN, new OnBehalfRequest(REASON, CODE)));
        UUID subject = UUID.randomUUID();

        as(() -> {
            validation.notice(ADMIN, grant, new OnBehalfNotice("LEGAL_REVIEWER",
                    LocalizedMessage.of("Visa juridique", "Legal approval"), "PRODUCT_VERSION", subject,
                    "AUTO-PART-GN " + "1".repeat(400), "/produits/atelier/AUTO-PART-GN/1.0"));
            return null;
        });

        String row = OwnerDatabase.queryForString("select kind || '|' || queue || '|'"
                + " || array_to_string(excluded_usernames, ',') || '|' || subject_type || '|' || link || '|' || title_fr"
                + " from task.task where tenant_id = '" + tenant + "' and subject_id = '" + subject + "'");
        String[] parts = row.split("\\|");
        assertThat(parts[0]).isEqualTo("INFORMATION_NOTICE");
        assertThat(parts[1]).isEqualTo("LEGAL_REVIEWER");
        assertThat(parts[2]).isEqualTo("awa");
        assertThat(parts[3]).isEqualTo("PRODUCT_VERSION");
        assertThat(parts[4]).isEqualTo("/produits/atelier/AUTO-PART-GN/1.0");
        assertThat(parts[5]).startsWith("Visa juridique au nom de la Direction juridique : AUTO-PART-GN 111")
                .contains("— par awa, motif : " + REASON)
                .hasSizeLessThanOrEqualTo(300);
    }

    @Test
    void la_formule_au_nom_de_suit_l_elision() {
        assertThat(AdminValidation.onBehalfOf("LEGAL_REVIEWER").in("fr")).isEqualTo("au nom de la Direction juridique");
        assertThat(AdminValidation.onBehalfOf("TENANT_ADMIN").in("fr")).isEqualTo("au nom d'un autre administrateur");
        assertThat(AdminValidation.onBehalfOf("CLIENT").in("fr")).isEqualTo("au nom du client");
        assertThat(AdminValidation.onBehalfOf("RISK_CARRIER").in("en")).isEqualTo("on behalf of the risk carrier");
    }

    @Test
    void le_recours_est_refuse_quand_l_action_normale_est_permise() {
        Throwable thrown = catchThrowable(() -> AdminValidation.requireNeeded(true));

        assertThat(thrown).isInstanceOf(BusinessException.class);
        assertThat(((BusinessException) thrown).code()).isEqualTo(ErrorCode.ON_BEHALF_NOT_NEEDED);
        assertThatCode(() -> AdminValidation.requireNeeded(false)).doesNotThrowAnyException();
    }

    @Test
    void la_demande_ne_montre_jamais_le_code() {
        assertThat(new OnBehalfRequest("motif valable", CODE).toString()).doesNotContain(CODE).contains("***");
    }

    @Test
    void la_demande_se_lit_dans_le_corps_json() {
        JsonMapper json = JsonMapper.builder().build();

        assertThat(OnBehalfRequest.from(null)).isNull();
        assertThat(OnBehalfRequest.from(json.readTree("{\"comment\": \"ok\"}"))).isNull();
        assertThat(OnBehalfRequest.from(json.readTree("{\"onBehalf\": null}"))).isNull();
        OnBehalfRequest read = OnBehalfRequest.from(
                json.readTree("{\"onBehalf\": {\"reason\": \"" + REASON + "\", \"code\": \"" + CODE + "\"}}"));
        assertThat(read.reason()).isEqualTo(REASON);
        assertThat(read.code()).isEqualTo(CODE);
        Throwable notObject = catchThrowable(() -> OnBehalfRequest.from(json.readTree("{\"onBehalf\": \"x\"}")));
        assertThat(((BusinessException) notObject).violations().getFirst().pointer()).isEqualTo("/onBehalf");
    }

    private int failedAttempts() {
        return OwnerDatabase.queryForInt("select failed_attempts from org.admin_validation_code where tenant_id = '"
                + tenant + "' and username = 'awa'");
    }
}
