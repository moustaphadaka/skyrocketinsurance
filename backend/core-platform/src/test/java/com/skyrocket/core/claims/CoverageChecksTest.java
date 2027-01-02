package com.skyrocket.core.claims;

import static org.assertj.core.api.Assertions.assertThat;

import com.skyrocket.core.claims.CoverageChecks.CheckInput;
import com.skyrocket.core.claims.CoverageChecks.DueInvoice;
import com.skyrocket.core.claims.CoverageChecks.SubscribedCoverage;
import com.skyrocket.core.product.LocalizedText;
import com.skyrocket.core.referential.JurisdictionPack.ClaimDeclaration;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;

class CoverageChecksTest {

    private static final Instant STARTS_AT = Instant.parse("2026-06-01T10:00:00Z");
    private static final Instant OCCURRED_AT = Instant.parse("2027-01-07T15:00:00Z");
    private static final Instant DECLARED_AT = Instant.parse("2027-01-08T09:00:00Z");
    private static final SubscribedCoverage RC = new SubscribedCoverage("RC", new LocalizedText("Responsabilité civile",
            "Third-party liability"), "LIABILITY",
            List.of(new LocalizedText("illimité par sinistre", "unlimited per claim")), List.of());
    private static final SubscribedCoverage DTA = new SubscribedCoverage("DTA", new LocalizedText(
            "Dommages tous accidents", "All-accident damage"), "OWN_DAMAGE",
            List.of(new LocalizedText("5 000 000 GNF par sinistre", "5,000,000 GNF per claim")),
            List.of(new LocalizedText("10 % du sinistre, minimum 50 000 GNF", "10% of the claim, minimum 50,000 GNF")));

    private static CheckInput input() {
        return new CheckInput(ClaimNature.COLLISION, OCCURRED_AT, DECLARED_AT, STARTS_AT, "IN_FORCE",
                List.of(new DueInvoice("QUI-2026-000001", LocalDate.parse("2026-06-01"), false,
                        Instant.parse("2026-06-01T09:00:00Z"))),
                List.of(RC, DTA), Optional.of(new ClaimDeclaration(5, 2)), true, true, 30);
    }

    private static CoverageCheck check(CheckInput input, CheckCode code) {
        return CoverageChecks.evaluate(input).stream().filter(c -> c.code() == code).findFirst().orElseThrow();
    }

    private static CheckInput occurred(CheckInput in, Instant occurredAt) {
        return new CheckInput(in.nature(), occurredAt, in.declaredAt(), in.policyStartsAt(), in.statusOnLossDay(),
                in.invoices(), in.coverages(), in.declaration(), in.driverLicenceValid(), in.usageAsDeclared(),
                in.earlyClaimDays());
    }

    private static CheckInput status(String status) {
        CheckInput in = input();
        return new CheckInput(in.nature(), in.occurredAt(), in.declaredAt(), in.policyStartsAt(), status, in.invoices(),
                in.coverages(), in.declaration(), in.driverLicenceValid(), in.usageAsDeclared(), in.earlyClaimDays());
    }

    private static CheckInput invoices(DueInvoice... invoices) {
        CheckInput in = input();
        return new CheckInput(in.nature(), in.occurredAt(), in.declaredAt(), in.policyStartsAt(), in.statusOnLossDay(),
                List.of(invoices), in.coverages(), in.declaration(), in.driverLicenceValid(), in.usageAsDeclared(),
                in.earlyClaimDays());
    }

    private static CheckInput declared(ClaimNature nature, String occurredOn, String declaredOn,
            Optional<ClaimDeclaration> declaration) {
        CheckInput in = input();
        return new CheckInput(nature, Instant.parse(occurredOn + "T15:00:00Z"), Instant.parse(declaredOn + "T09:00:00Z"),
                in.policyStartsAt(), in.statusOnLossDay(), in.invoices(), List.of(RC, DTA,
                        new SubscribedCoverage("VOL", new LocalizedText("Vol", null), "THEFT", List.of(), List.of())),
                declaration, in.driverLicenceValid(), in.usageAsDeclared(), in.earlyClaimDays());
    }

    private static CheckInput driver(Boolean licenceValid, Boolean usageAsDeclared) {
        CheckInput in = input();
        return new CheckInput(in.nature(), in.occurredAt(), in.declaredAt(), in.policyStartsAt(), in.statusOnLossDay(),
                in.invoices(), in.coverages(), in.declaration(), licenceValid, usageAsDeclared, in.earlyClaimDays());
    }

    @Test
    void les_six_verifications_dans_l_ordre_et_tout_conforme() {
        List<CoverageCheck> checks = CoverageChecks.evaluate(input());

        assertThat(checks).extracting(CoverageCheck::code).containsExactly(CheckCode.IN_FORCE, CheckCode.PREMIUM_PAID,
                CheckCode.COVERAGE, CheckCode.EXCLUSION, CheckCode.DECLARATION_DELAY, CheckCode.EARLY_CLAIM);
        assertThat(checks).extracting(CoverageCheck::outcome).containsOnly(CheckOutcome.PASSED);
        assertThat(CoverageChecks.automatic(checks)).isTrue();
    }

    @Test
    void un_sinistre_le_jour_de_la_prise_d_effet_avant_l_heure_d_effet_n_est_pas_couvert() {
        CoverageCheck check = check(occurred(input(), Instant.parse("2026-06-01T08:00:00Z")), CheckCode.IN_FORCE);

        assertThat(check.outcome()).isEqualTo(CheckOutcome.FAILED);
        assertThat(check.message().fr()).contains("avant la prise d'effet");
        assertThat(check(occurred(input(), Instant.parse("2026-06-01T10:00:00Z")), CheckCode.IN_FORCE).outcome())
                .isEqualTo(CheckOutcome.PASSED);
    }

    @Test
    void un_contrat_qui_n_etait_pas_en_vigueur_le_jour_du_sinistre_echoue() {
        for (String status : List.of("SUSPENDED", "CANCELLED", "VOID", "EXPIRED")) {
            CoverageCheck check = check(status(status), CheckCode.IN_FORCE);
            assertThat(check.outcome()).as(status).isEqualTo(CheckOutcome.FAILED);
        }
        assertThat(check(status(null), CheckCode.IN_FORCE).outcome()).isEqualTo(CheckOutcome.FAILED);
        assertThat(check(status("SUSPENDED"), CheckCode.IN_FORCE).message().fr()).contains("suspendu");
    }

    @Test
    void une_echeance_echue_non_payee_avant_le_sinistre_est_a_verifier() {
        DueInvoice paidLate = new DueInvoice("QUI-2027-000002", LocalDate.parse("2027-01-05"), false,
                Instant.parse("2027-01-07T16:00:00Z"));
        DueInvoice unpaid = new DueInvoice("QUI-2027-000003", LocalDate.parse("2027-01-07"), false, null);

        CoverageCheck late = check(invoices(paidLate), CheckCode.PREMIUM_PAID);
        assertThat(late.outcome()).isEqualTo(CheckOutcome.WARNING);
        assertThat(late.message().fr()).contains("QUI-2027-000002");
        assertThat(check(invoices(unpaid), CheckCode.PREMIUM_PAID).outcome()).isEqualTo(CheckOutcome.WARNING);
    }

    @Test
    void les_echeances_annulees_ou_a_venir_sont_ignorees() {
        DueInvoice cancelled = new DueInvoice("QUI-2027-000004", LocalDate.parse("2027-01-05"), true, null);
        DueInvoice future = new DueInvoice("QUI-2027-000005", LocalDate.parse("2027-01-08"), false, null);
        DueInvoice paid = new DueInvoice("QUI-2027-000006", LocalDate.parse("2027-01-05"), false,
                Instant.parse("2027-01-07T14:59:00Z"));

        assertThat(check(invoices(cancelled, future, paid), CheckCode.PREMIUM_PAID).outcome())
                .isEqualTo(CheckOutcome.PASSED);
        assertThat(check(invoices(), CheckCode.PREMIUM_PAID).outcome()).isEqualTo(CheckOutcome.PASSED);
    }

    @Test
    void un_vol_sur_un_contrat_rc_seule_n_est_pas_couvert() {
        CheckInput in = input();
        CheckInput theft = new CheckInput(ClaimNature.THEFT, in.occurredAt(), in.declaredAt(), in.policyStartsAt(),
                in.statusOnLossDay(), in.invoices(), List.of(RC), in.declaration(), null, null, in.earlyClaimDays());

        List<CoverageCheck> checks = CoverageChecks.evaluate(theft);

        CoverageCheck coverage = checks.get(2);
        assertThat(coverage.code()).isEqualTo(CheckCode.COVERAGE);
        assertThat(coverage.outcome()).isEqualTo(CheckOutcome.FAILED);
        assertThat(coverage.message().fr()).contains("Vol");
        assertThat(CoverageChecks.automatic(checks)).isFalse();
    }

    @Test
    void une_collision_est_couverte_par_les_dommages_et_la_rc_avec_plafonds_et_franchises() {
        CoverageCheck coverage = check(input(), CheckCode.COVERAGE);

        assertThat(coverage.outcome()).isEqualTo(CheckOutcome.PASSED);
        assertThat(coverage.message().fr()).contains("Responsabilité civile", "Dommages tous accidents",
                "5 000 000 GNF par sinistre", "10 % du sinistre, minimum 50 000 GNF");
        assertThat(coverage.message().en()).contains("All-accident damage", "5,000,000 GNF per claim");
    }

    @Test
    void chaque_nature_de_sinistre_repond_a_des_natures_de_garantie() {
        assertThat(ClaimNature.COLLISION.coverageNatures()).containsExactlyInAnyOrder("OWN_DAMAGE", "LIABILITY");
        assertThat(ClaimNature.BODILY_INJURY.coverageNatures())
                .containsExactlyInAnyOrder("LIABILITY", "DRIVER_PERSONAL_ACCIDENT", "PASSENGERS");
        assertThat(ClaimNature.NATURAL_EVENT.coverageNatures()).containsExactly("NATURAL_EVENTS");
        assertThat(ClaimNature.BREAKDOWN.coverageNatures()).containsExactly("ASSISTANCE");
        assertThat(ClaimNature.LEGAL_DISPUTE.coverageNatures()).containsExactly("LEGAL_DEFENCE");
        for (ClaimNature nature : ClaimNature.values()) {
            assertThat(nature.coverageNatures()).as(nature.name()).isNotEmpty();
            assertThat(nature.label().fr()).as(nature.name()).isNotBlank();
        }
    }

    @Test
    void un_conducteur_sans_permis_ou_un_usage_non_declare_est_a_verifier() {
        assertThat(check(driver(null, null), CheckCode.EXCLUSION).outcome()).isEqualTo(CheckOutcome.NOT_APPLICABLE);
        assertThat(check(driver(false, true), CheckCode.EXCLUSION).outcome()).isEqualTo(CheckOutcome.WARNING);
        assertThat(check(driver(true, false), CheckCode.EXCLUSION).outcome()).isEqualTo(CheckOutcome.WARNING);
        assertThat(check(driver(true, null), CheckCode.EXCLUSION).outcome()).isEqualTo(CheckOutcome.PASSED);
        assertThat(check(driver(false, false), CheckCode.EXCLUSION).message().fr()).contains("permis", "usage");
    }

    @Test
    void les_jours_ouvres_excluent_les_week_ends() {
        assertThat(CoverageChecks.workingDaysBetween(LocalDate.parse("2027-01-07"), LocalDate.parse("2027-01-15")))
                .isEqualTo(6);
        assertThat(CoverageChecks.workingDaysBetween(LocalDate.parse("2027-01-08"), LocalDate.parse("2027-01-11")))
                .isEqualTo(1);
        assertThat(CoverageChecks.workingDaysBetween(LocalDate.parse("2027-01-08"), LocalDate.parse("2027-01-09")))
                .isZero();
        assertThat(CoverageChecks.workingDaysBetween(LocalDate.parse("2027-01-07"), LocalDate.parse("2027-01-07")))
                .isZero();
    }

    @Test
    void une_declaration_au_dela_du_delai_legal_est_tardive() {
        Optional<ClaimDeclaration> cima = Optional.of(new ClaimDeclaration(5, 2));

        CoverageCheck late = check(declared(ClaimNature.COLLISION, "2027-01-07", "2027-01-15", cima),
                CheckCode.DECLARATION_DELAY);
        assertThat(late.outcome()).isEqualTo(CheckOutcome.WARNING);
        assertThat(late.message().fr()).isEqualTo("Déclaration tardive : 6 jours ouvrés pour un délai de 5.");
        assertThat(check(declared(ClaimNature.COLLISION, "2027-01-07", "2027-01-14", cima),
                CheckCode.DECLARATION_DELAY).outcome()).isEqualTo(CheckOutcome.PASSED);
    }

    @Test
    void le_vol_a_son_propre_delai_et_un_pack_sans_delai_ne_verifie_rien() {
        Optional<ClaimDeclaration> cima = Optional.of(new ClaimDeclaration(5, 2));

        assertThat(check(declared(ClaimNature.THEFT, "2027-01-07", "2027-01-11", cima), CheckCode.DECLARATION_DELAY)
                .outcome()).isEqualTo(CheckOutcome.PASSED);
        assertThat(check(declared(ClaimNature.THEFT, "2027-01-07", "2027-01-12", cima), CheckCode.DECLARATION_DELAY)
                .outcome()).isEqualTo(CheckOutcome.WARNING);
        assertThat(check(declared(ClaimNature.COLLISION, "2027-01-07", "2027-02-26", Optional.empty()),
                CheckCode.DECLARATION_DELAY).outcome()).isEqualTo(CheckOutcome.NOT_APPLICABLE);
    }

    @Test
    void un_sinistre_dans_les_trente_jours_de_la_prise_d_effet_est_precoce() {
        CoverageCheck early = check(occurred(input(), STARTS_AT.plus(Duration.ofDays(29))), CheckCode.EARLY_CLAIM);

        assertThat(early.outcome()).isEqualTo(CheckOutcome.WARNING);
        assertThat(early.message().fr()).contains("29 jours");
        assertThat(check(occurred(input(), STARTS_AT.plus(Duration.ofDays(30))), CheckCode.EARLY_CLAIM).outcome())
                .isEqualTo(CheckOutcome.PASSED);
    }

    @Test
    void la_decision_automatique_exige_aucune_reserve() {
        assertThat(CoverageChecks.automatic(CoverageChecks.evaluate(driver(null, null)))).isTrue();
        assertThat(CoverageChecks.automatic(CoverageChecks.evaluate(driver(false, true)))).isFalse();
        assertThat(CoverageChecks.automatic(CoverageChecks.evaluate(status("SUSPENDED")))).isFalse();
    }
}
